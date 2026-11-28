# RutaBus - matriz de pruebas de rendimiento: 1 instancia vs 2 instancias detras de Nginx.
#
#   .\scripts\prueba-rendimiento.ps1             # matriz completa (unos 35 minutos)
#   .\scripts\prueba-rendimiento.ps1 -Rapida     # comprobacion corta (1 usuario, 1 repeticion)
#
# Requiere el sistema levantado: docker compose up -d --wait
# ATENCION: antes de cada corrida vacia reserva y evento_outbox, la cola de notificaciones y las
# tablas del worker (notificacion, evento_procesado) de Docker Compose
# (para que todas las corridas empiecen igual). No toca el catalogo ni las opiniones.
#
# Resultado en rendimiento\resultados\<fecha>\:
#   resumen.csv   una fila por corrida y operacion (se versiona)
#   control.csv   consultas de control despues de cada corrida (retenciones huerfanas, duplicados)
#   recursos.csv  docker stats cada 5 s
#   entorno.txt   hardware, versiones, limites y opciones de la JVM
#   crudo\        una fila por solicitud (no se versiona)

param(
    [int]   $Repeticiones = 3,
    [int[]] $Usuarios = @(1, 10, 50, 100),
    [int[]] $UsuariosB = @(1, 10, 50),
    [int]   $Rampa = 5,
    [int]   $Medicion = 30,
    [int]   $Pausa = 5,
    [int]   $Calentamiento = 30,
    [switch] $Rapida,
    [string] $Url = 'http://127.0.0.1:8080'
)

$ErrorActionPreference = 'Stop'
if ($Rapida) { $Repeticiones = 1; $Usuarios = @(1); $UsuariosB = @(1); $Rampa = 2; $Medicion = 5; $Pausa = 1; $Calentamiento = 5 }

$raiz = Split-Path -Parent $PSScriptRoot
$reservas = Join-Path $raiz 'bus-reservas'
$nombre = (Get-Date -Format 'yyyyMMdd-HHmmss') + $(if ($Rapida) { '-rapida' } else { '' })
$salida = Join-Path $raiz "rendimiento\resultados\$nombre"
New-Item -ItemType Directory -Force $salida | Out-Null
$marca = Join-Path $salida 'corrida-actual.txt'
$javaSocket = "-Djdk.net.unixdomain.tmpdir=$env:PUBLIC"   # ver README: Windows y %TEMP% con espacios

# docker compose escribe su progreso en stderr; en Windows PowerShell 5.1 eso no debe tratarse
# como error. Se descarta la salida y se revisa el codigo de salida.
function Invoke-Compose {
    $anterior = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { docker compose @args 2>&1 | Out-Null; $codigo = $LASTEXITCODE }
    finally { $ErrorActionPreference = $anterior }
    if ($codigo -ne 0) { throw "docker compose $($args -join ' ') termino con codigo $codigo" }
}

function Invoke-Sql([string] $sql) {
    (docker compose exec -T postgres psql -U rutabus -d rutabus -tA -c $sql | Out-String).Trim()
}

# Deja reservas, outbox, cola y notificaciones en el mismo estado vacio antes de cada corrida.
# Vaciar solo reservas y outbox descuadraria "eventos = notificaciones" en la base del worker.
function Clear-Datos {
    Invoke-Sql 'TRUNCATE reserva, evento_outbox' | Out-Null
    docker compose exec -T rabbitmq rabbitmqctl -q purge_queue notificaciones.reserva-confirmada 2>$null | Out-Null
    docker compose exec -T postgres psql -U rutabus -d notificaciones -tA -c 'TRUNCATE notificacion, evento_procesado' | Out-Null
}

function Get-Reparto {
    $vistas = @{}
    for ($i = 0; $i -lt 8; $i++) {
        $r = Invoke-WebRequest "$Url/hola" -UseBasicParsing -TimeoutSec 5
        $vistas[$r.Headers['X-Instancia']] = 1 + [int]$vistas[$r.Headers['X-Instancia']]
    }
    ($vistas.Keys | Sort-Object) -join ','
}

function Set-Configuracion([string] $config) {
    Write-Host "== Configuracion: $config"
    if ($config -eq '2-instancias') {
        $env:NGINX_CONF = 'dos-instancias'
        Invoke-Compose up -d --wait reservas-1 reservas-2
    } else {
        $env:NGINX_CONF = 'una-instancia'
    }
    Invoke-Compose up -d --wait --no-deps --force-recreate nginx
    if ($config -eq '1-instancia') { Invoke-Compose stop reservas-2 }
    $esperado = if ($config -eq '2-instancias') { 'reservas-1,reservas-2' } else { 'reservas-1' }
    $visto = Get-Reparto
    if ($visto -ne $esperado) { throw "Nginx no quedo en $config (responde: $visto)" }
    Write-Host "   Nginx reparte entre: $visto"
}

function Invoke-Carga([string] $config, [string] $escenario, [int] $usuarios, [int] $rep, [int] $rampa, [int] $medicion, [string] $carpeta) {
    & java $javaSocket tools\PruebaRendimiento.java --url $Url --config $config --escenario $escenario `
        --usuarios $usuarios --repeticion $rep --rampa $rampa --medicion $medicion --salida $carpeta
    if ($LASTEXITCODE -ne 0) { throw "Fallo la corrida $config $escenario u=$usuarios r=$rep" }
}

function Invoke-Corrida([string] $config, [string] $escenario, [int] $usuarios, [int] $rep) {
    $etiqueta = "$config,$escenario,$usuarios,$rep"
    Set-Content -Path $marca -Value $etiqueta
    Clear-Datos
    Write-Host "-- $config | escenario $escenario | $usuarios usuarios | repeticion $rep"
    Invoke-Carga $config $escenario $usuarios $rep $Rampa $Medicion $salida
    Start-Sleep -Seconds 2   # deja terminar respuestas tardias antes del control
    $control = Invoke-Sql @"
SELECT count(*) FILTER (WHERE estado = 'RETENIDA') || ',' || count(*) FILTER (WHERE estado = 'CONFIRMADA') || ',' ||
       (SELECT count(*) FROM (SELECT 1 FROM reserva WHERE estado IN ('RETENIDA','CONFIRMADA')
        GROUP BY viaje_id, asiento HAVING count(*) > 1) d)
FROM reserva
"@
    Add-Content -Path (Join-Path $salida 'control.csv') -Value "$etiqueta,$control"
    Set-Content -Path $marca -Value 'pausa'
    Start-Sleep -Seconds $Pausa
}

Push-Location $raiz
$muestreo = $null
try {
    $estado = docker compose ps --format '{{.Service}}={{.Health}}' postgres reservas-1 nginx
    if (($estado | Where-Object { $_ -notmatch '=healthy$' }).Count -gt 0) {
        throw "El sistema no esta listo ($($estado -join ', ')). Ejecuta: docker compose up -d --wait"
    }
    Set-Content -Path (Join-Path $salida 'control.csv') -Value 'config,escenario,usuarios,repeticion,retenidas_restantes,confirmadas,duplicados'

    & (Join-Path $PSScriptRoot 'registrar-entorno.ps1') -Archivo (Join-Path $salida 'entorno.txt') | Out-Null
    Add-Content (Join-Path $salida 'entorno.txt') @"

[Parametros de la matriz]
Repeticiones: $Repeticiones | Usuarios A: $($Usuarios -join ', ') | Usuarios B: $($UsuariosB -join ', ')
Rampa descartada: $Rampa s | Medicion: $Medicion s | Pausa: $Pausa s
Calentamiento de la JVM tras cada cambio de configuracion: $Calentamiento s con 10 usuarios (escenario A, descartado)
Orden de configuraciones: se alterna en cada repeticion
Antes de cada corrida: TRUNCATE reserva, evento_outbox, notificacion, evento_procesado y vaciado de la cola
"@

    # docker stats cada 5 s, etiquetado con la corrida en curso.
    $recursos = Join-Path $salida 'recursos.csv'
    Set-Content -Path $recursos -Value 'fecha,corrida_config,corrida_escenario,corrida_usuarios,corrida_repeticion,contenedor,cpu,memoria'
    Set-Content -Path $marca -Value 'inicio'
    $muestreo = Start-Job -ArgumentList $recursos, $marca, $raiz -ScriptBlock {
        param($archivo, $marca, $raiz)
        Set-Location $raiz
        while ($true) {
            $corrida = (Get-Content $marca -ErrorAction SilentlyContinue | Select-Object -First 1)
            if ($corrida -notmatch ',') { $corrida = "$corrida,,," }
            $ahora = Get-Date -Format 'o'
            docker stats --no-stream --format '{{.Name}},{{.CPUPerc}},{{.MemUsage}}' |
                ForEach-Object { Add-Content -Path $archivo -Value "$ahora,$corrida,$_" }
            Start-Sleep -Seconds 5
        }
    }

    Push-Location $reservas
    try {
        for ($rep = 1; $rep -le $Repeticiones; $rep++) {
            $orden = if ($rep % 2 -eq 1) { @('2-instancias', '1-instancia') } else { @('1-instancia', '2-instancias') }
            foreach ($config in $orden) {
                Set-Configuracion $config
                Write-Host "   Calentamiento de la JVM: $Calentamiento s (descartado)"
                Set-Content -Path $marca -Value 'calentamiento'
                Clear-Datos
                Invoke-Carga "calentamiento-$config" 'A' 10 $rep 0 $Calentamiento (Join-Path $salida 'calentamiento') | Out-Null
                foreach ($u in $Usuarios) { Invoke-Corrida $config 'A' $u $rep }
                foreach ($u in $UsuariosB) { Invoke-Corrida $config 'B' $u $rep }
            }
        }
    } finally { Pop-Location }

    Write-Host "== Resultados en $salida"
    $python = Join-Path $raiz '.venv\Scripts\python.exe'
    # La comprobacion rapida no reemplaza las figuras y la tabla oficiales del informe.
    if ($Rapida) { Write-Host 'Comprobacion rapida: no se regeneran las figuras del informe.' }
    elseif (Test-Path $python) { & $python -I (Join-Path $raiz 'rendimiento\graficos.py') $salida }
    else { Write-Host 'Sin .venv: para los graficos ver rendimiento\README.md' }
} finally {
    if ($muestreo) { Stop-Job $muestreo; Remove-Job $muestreo }
    if (Test-Path $marca) { Remove-Item $marca }
    # Deja el sistema como estaba: dos instancias detras de Nginx.
    Remove-Item Env:NGINX_CONF -ErrorAction SilentlyContinue
    Invoke-Compose up -d --wait
    Invoke-Compose up -d --wait --no-deps --force-recreate nginx
    Pop-Location
}
