# RutaBus - prueba de extremo a extremo del sistema levantado con Docker Compose.
#
#   .\scripts\prueba-e2e.ps1              # sobre los datos actuales (no borra nada)
#   .\scripts\prueba-e2e.ps1 -Estricto    # tras "docker compose down -v": exige ventas = notificaciones
#
# Comprueba: salud de los 6 servicios, version y reparto entre instancias, 1/99 por Nginx,
# venta -> evento -> notificacion, efecto unico ante un evento repetido y consultas de control.
# Guarda el resultado en bus-reservas\evidencias\e2e-<fecha>.txt.

param(
    [int] $Ventas = 10,
    [switch] $Estricto,
    [string] $Url = 'http://127.0.0.1:8080'
)

$ErrorActionPreference = 'Stop'
$raiz = Split-Path -Parent $PSScriptRoot
$reservas = Join-Path $raiz 'bus-reservas'
$lineas = New-Object System.Collections.Generic.List[string]
$fallas = New-Object System.Collections.Generic.List[string]

function Write-Linea([string] $texto) { $lineas.Add($texto); Write-Host $texto }
function Test-Condicion([bool] $ok, [string] $texto) {
    Write-Linea ("  [{0}] {1}" -f $(if ($ok) { 'OK' } else { 'FALLA' }), $texto)
    if (-not $ok) { $fallas.Add($texto) }
}
function Invoke-Sql([string] $base, [string] $sql) {
    (docker compose exec -T postgres psql -U rutabus -d $base -tA -c $sql | Out-String).Trim()
}
function Wait-Hasta([scriptblock] $condicion, [int] $segundos) {
    $limite = (Get-Date).AddSeconds($segundos)
    while ((Get-Date) -lt $limite) { if (& $condicion) { return $true }; Start-Sleep -Milliseconds 500 }
    return (& $condicion)
}

Push-Location $raiz
try {
    Write-Linea "RutaBus - prueba de extremo a extremo - $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')"
    Write-Linea "Modo: $(if ($Estricto) { 'estricto (base nueva)' } else { 'sobre los datos actuales' })"

    Write-Linea '1. Salud de los servicios'
    foreach ($s in 'postgres', 'rabbitmq', 'reservas-1', 'reservas-2', 'notificaciones-worker', 'nginx') {
        $salud = (docker compose ps --format '{{.Health}}' $s | Out-String).Trim()
        Test-Condicion ($salud -eq 'healthy') "$s esta $salud"
    }
    if ($fallas.Count -gt 0) { throw 'El sistema no esta sano. Ejecuta: docker compose up -d --wait' }

    Write-Linea '2. Version y reparto entre instancias (/hola x6)'
    $vistas = @{}; $versiones = @{}
    for ($i = 0; $i -lt 6; $i++) {
        $h = Invoke-RestMethod "$Url/hola" -TimeoutSec 5
        $vistas[$h.instancia] = 1 + [int]$vistas[$h.instancia]; $versiones[$h.version] = 1
    }
    Test-Condicion ($vistas.Keys.Count -eq 2) "Responden: $(($vistas.Keys | Sort-Object) -join ', ')"
    Test-Condicion (($versiones.Keys -join ',') -eq '0.4.0') "Version: $($versiones.Keys -join ', ')"

    Write-Linea '3. 100 solicitudes al mismo asiento por Nginx (ClienteConcurrente)'
    Push-Location $reservas
    try {
        $salida = & java "-Djdk.net.unixdomain.tmpdir=$env:PUBLIC" tools\ClienteConcurrente.java $Url 2>&1 | Out-String
        $codigo = $LASTEXITCODE
    } finally { Pop-Location }
    $resumen = ($salida -split "`r?`n" | Where-Object { $_ -match '\(201\)|\(409\)|Otros errores|instancia' }) -join ' | '
    Test-Condicion ($codigo -eq 0) "1/99: $resumen"

    Write-Linea "4. $Ventas ventas -> eventos -> notificaciones"
    $viaje = $null; $libres = @()
    foreach ($v in ((Invoke-RestMethod "$Url/api/viajes") | Where-Object { $_.id -ne 'LIM-ICA-01' } | Sort-Object { Get-Random })) {
        $libres = @((Invoke-RestMethod "$Url/api/viajes/$($v.id)/asientos") | Where-Object estado -eq 'DISPONIBLE' | Select-Object -First $Ventas)
        if ($libres.Count -ge $Ventas) { $viaje = $v.id; break }
    }
    if (-not $viaje) { throw "No hay un viaje con $Ventas asientos libres." }
    $ids = @(); $codigos = @{}
    foreach ($a in $libres) {
        $cuerpo = @{ viajeId = $viaje; asiento = $a.numero; cliente = 'Prueba E2E' } | ConvertTo-Json
        $r = Invoke-WebRequest -Method Post "$Url/api/reservas" -Body $cuerpo -ContentType 'application/json' -UseBasicParsing
        $id = ($r.Content | ConvertFrom-Json).id
        $c = Invoke-WebRequest -Method Post "$Url/api/reservas/$id/confirmacion" -UseBasicParsing
        $codigos["$($r.StatusCode)/$($c.StatusCode)"] = 1 + [int]$codigos["$($r.StatusCode)/$($c.StatusCode)"]
        $ids += $id
    }
    Test-Condicion ($codigos['201/200'] -eq $Ventas) "Retener/confirmar en ${viaje}: $(($codigos.GetEnumerator() | ForEach-Object { "$($_.Name) x$($_.Value)" }) -join ', ')"
    $lista = ($ids | ForEach-Object { "'$_'" }) -join ','
    $t0 = Get-Date
    $todas = Wait-Hasta { [int](Invoke-Sql 'notificaciones' "SELECT count(*) FROM notificacion WHERE reserva_id IN ($lista)") -eq $Ventas } 20
    $demora = [int]((Get-Date) - $t0).TotalMilliseconds
    $eventos = Invoke-Sql 'rutabus' "SELECT count(*) || ' eventos, ' || count(*) FILTER (WHERE publicado_en IS NOT NULL) || ' publicados' FROM evento_outbox WHERE agregado_id IN ($lista)"
    Test-Condicion $todas "Outbox: $eventos; notificaciones de estas ventas: $(Invoke-Sql 'notificaciones' "SELECT count(*) FROM notificacion WHERE reserva_id IN ($lista)") (en $demora ms tras la ultima venta)"

    Write-Linea '5. Efecto unico ante un evento repetido'
    $evento = ((Invoke-Sql 'rutabus' "UPDATE evento_outbox SET publicado_en = NULL WHERE agregado_id = '$($ids[0])' RETURNING id") -split "`r?`n")[0].Trim()
    $repetido = Wait-Hasta { (Invoke-Sql 'notificaciones' "SELECT entregas FROM evento_procesado WHERE evento_id = '$evento'") -eq '2' } 20
    $estado = Invoke-Sql 'notificaciones' "SELECT 'entregas=' || entregas || ', notificaciones=' || (SELECT count(*) FROM notificacion n WHERE n.evento_id = e.evento_id) FROM evento_procesado e WHERE evento_id = '$evento'"
    Test-Condicion ($repetido -and $estado -like '*notificaciones=1') "Evento reenviado: $estado"

    Write-Linea '6. Consultas de control'
    $duplicados = Invoke-Sql 'rutabus' "SELECT count(*) FROM (SELECT 1 FROM reserva WHERE estado IN ('RETENIDA','CONFIRMADA') GROUP BY viaje_id, asiento HAVING count(*) > 1) d"
    Test-Condicion ($duplicados -eq '0') "Asientos con dos reservas activas: $duplicados"
    $pendientes = $null
    $sinPendientes = Wait-Hasta { ($script:pendientes = Invoke-Sql 'rutabus' 'SELECT count(*) FROM evento_outbox WHERE publicado_en IS NULL') -eq '0' } 15
    Test-Condicion $sinPendientes "Eventos pendientes en el outbox: $pendientes"
    $eventosTotal = [int](Invoke-Sql 'rutabus' 'SELECT count(*) FROM evento_outbox')
    $procesados = [int](Invoke-Sql 'notificaciones' 'SELECT count(*) FROM evento_procesado')
    $notificaciones = [int](Invoke-Sql 'notificaciones' 'SELECT count(*) FROM notificacion')
    $ventasTotal = [int](Invoke-Sql 'rutabus' "SELECT count(*) FROM reserva WHERE estado = 'CONFIRMADA'")
    Test-Condicion (($eventosTotal -eq $procesados) -and ($procesados -eq $notificaciones)) "Eventos del outbox: $eventosTotal = procesados por el worker: $procesados = notificaciones: $notificaciones"
    if ($Estricto) {
        Test-Condicion ($ventasTotal -eq $notificaciones) "Ventas confirmadas: $ventasTotal = notificaciones: $notificaciones"
    } else {
        Write-Linea "  [INFO] Ventas confirmadas: $ventasTotal, notificaciones: $notificaciones (la igualdad se exige con -Estricto sobre una base nueva)"
    }
    $dlq = ((docker compose exec -T rabbitmq rabbitmqctl -q list_queues name messages | Out-String) -split "`r?`n" |
        Where-Object { $_ -match '\.dlq' }) -join ''
    Write-Linea "  [INFO] Cola de errores: $($dlq -replace '\s+', ' ')"

    Write-Linea ''
    if ($fallas.Count -eq 0) { Write-Linea 'RESULTADO: todas las comprobaciones pasaron.' }
    else { Write-Linea "RESULTADO: REVISAR, $($fallas.Count) comprobacion(es) fallaron." }
} finally {
    $carpeta = Join-Path $reservas 'evidencias'
    New-Item -ItemType Directory -Force $carpeta | Out-Null
    $archivo = Join-Path $carpeta ("e2e-" + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.txt')
    $lineas | Set-Content -Encoding utf8 $archivo
    Write-Host "Evidencia: $archivo"
    Pop-Location
}
if ($fallas.Count -gt 0) { exit 1 }
