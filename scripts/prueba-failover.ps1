# RutaBus - prueba de tolerancia a fallos: una instancia cae bajo carga.
#
#   .\scripts\prueba-failover.ps1                 # docker stop (apagado ordenado, SIGTERM)
#   .\scripts\prueba-failover.ps1 -Modo kill      # docker kill (caida abrupta, SIGKILL)
#
# Requiere el sistema levantado: docker compose up -d --wait
# Que se espera: el servicio sigue respondiendo con reservas-2, cero asientos duplicados.
# Una solicitud que estaba EN CURSO en la instancia que cae puede terminar en 502: se cuenta.

param(
    [ValidateSet('stop', 'kill')] [string] $Modo = 'stop',
    [int] $Usuarios = 20,
    [int] $Segundos = 40,
    [int] $CaidaEnSegundos = 12,
    [string] $Url = 'http://127.0.0.1:8080'
)

$ErrorActionPreference = 'Stop'
$raiz = Split-Path -Parent $PSScriptRoot   # carpeta del repositorio (scripts\..)
$reservas = Join-Path $raiz 'bus-reservas'

function Get-Duplicados {
    $sql = "SELECT count(*) FROM (SELECT 1 FROM reserva WHERE estado IN ('RETENIDA','CONFIRMADA') GROUP BY viaje_id, asiento HAVING count(*) > 1) d"
    (docker compose -f (Join-Path $raiz 'docker-compose.yml') exec -T postgres psql -U rutabus -d rutabus -tA -c $sql).Trim()
}

Write-Host "== Prueba de failover: modo $Modo, $Usuarios usuarios, $Segundos s, caida de reservas-1 a los $CaidaEnSegundos s"
Push-Location $raiz
try {
    $estado = docker compose ps --format '{{.Service}}={{.Health}}' reservas-1 reservas-2 nginx
    if (($estado | Where-Object { $_ -notmatch '=healthy$' }).Count -gt 0) {
        throw "El sistema no esta listo ($($estado -join ', ')). Ejecuta: docker compose up -d --wait"
    }
    Write-Host "Duplicados antes: $(Get-Duplicados)"

    # En Windows, la JVM necesita una carpeta sin espacios para su socket interno (ver README).
    $argumentos = @("-Djdk.net.unixdomain.tmpdir=$env:PUBLIC", 'tools\CargaContinua.java', $Url, $Usuarios, $Segundos)
    $salida = Join-Path $env:TEMP 'rutabus-carga.out'
    $carga = Start-Process java -ArgumentList $argumentos -WorkingDirectory $reservas `
        -RedirectStandardOutput $salida -NoNewWindow -PassThru

    Start-Sleep -Seconds $CaidaEnSegundos
    $hora = Get-Date -Format 'HH:mm:ss.fff'
    if ($Modo -eq 'kill') { docker compose kill reservas-1 | Out-Null } else { docker compose stop reservas-1 | Out-Null }
    Write-Host "[$hora] reservas-1 detenida con docker $Modo"

    $carga.WaitForExit()
    Get-Content $salida | Write-Host

    Write-Host "== Recuperacion: se vuelve a iniciar reservas-1"
    docker compose start reservas-1 | Out-Null
    $listo = $false
    for ($i = 0; $i -lt 60 -and -not $listo; $i++) {
        Start-Sleep -Seconds 2
        $listo = (docker compose ps --format '{{.Health}}' reservas-1) -eq 'healthy'
    }
    Write-Host "reservas-1 healthy de nuevo: $listo"
    $vistas = @{}
    for ($i = 0; $i -lt 10; $i++) {
        $r = Invoke-WebRequest "$Url/hola" -UseBasicParsing -TimeoutSec 5
        $vistas[$r.Headers['X-Instancia']] = 1 + [int]$vistas[$r.Headers['X-Instancia']]
    }
    Write-Host "Reparto de /hola tras la recuperacion: $(($vistas.GetEnumerator() | Sort-Object Name | ForEach-Object { "$($_.Name)=$($_.Value)" }) -join ', ')"

    $duplicados = Get-Duplicados
    Write-Host "Asientos con dos reservas activas: $duplicados"
    if ($duplicados -ne '0') { Write-Host 'RESULTADO: REVISAR, hay asientos duplicados.'; exit 1 }
    Write-Host 'RESULTADO: el servicio siguio atendiendo y no hubo asientos duplicados.'
} finally { Pop-Location }
