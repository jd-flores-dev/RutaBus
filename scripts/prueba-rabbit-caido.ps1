# RutaBus - prueba de tolerancia a fallos: RabbitMQ cae y se sigue vendiendo.
#
#   .\scripts\prueba-rabbit-caido.ps1 [-Ventas 20]
#
# Requiere el sistema levantado: docker compose up -d --wait
# Que se espera:
#   1. Con RabbitMQ detenido, retener y confirmar responden normalmente (201 y 200).
#   2. Cada venta deja su evento PENDIENTE en el outbox (no se pierde).
#   3. Las instancias siguen sanas (su salud no depende de RabbitMQ).
#   4. Al volver RabbitMQ, los pendientes salen solos, sin intervencion.

param(
    [int] $Ventas = 20,
    [string] $Url = 'http://127.0.0.1:8080'
)

$ErrorActionPreference = 'Stop'
$raiz = Split-Path -Parent $PSScriptRoot

function Invoke-Sql([string] $sql) {
    (docker compose exec -T postgres psql -U rutabus -d rutabus -tA -c $sql | Out-String).Trim()
}
function Invoke-Compose {
    $anterior = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
    try { docker compose @args 2>&1 | Out-Null } finally { $ErrorActionPreference = $anterior }
}
function Get-Salud([string] $servicio) { (docker compose ps --format '{{.Health}}' $servicio | Out-String).Trim() }

Push-Location $raiz
try {
    foreach ($s in 'reservas-1', 'reservas-2', 'nginx', 'rabbitmq') {
        if ((Get-Salud $s) -ne 'healthy') { throw "$s no esta sano. Ejecuta: docker compose up -d --wait" }
    }
    # Un viaje con asientos libres (no LIM-ICA-01, que usa la prueba 1/99).
    $viajes = Invoke-RestMethod "$Url/api/viajes"
    $viaje = $null; $libres = @()
    foreach ($v in ($viajes | Where-Object { $_.id -ne 'LIM-ICA-01' } | Sort-Object { Get-Random })) {
        $libres = @((Invoke-RestMethod "$Url/api/viajes/$($v.id)/asientos") | Where-Object estado -eq 'DISPONIBLE' | Select-Object -First $Ventas)
        if ($libres.Count -ge $Ventas) { $viaje = $v.id; break }
    }
    if (-not $viaje) { throw "No hay un viaje con $Ventas asientos libres." }

    $antes = [int](Invoke-Sql 'SELECT count(*) FROM evento_outbox WHERE publicado_en IS NULL')
    Write-Host "== Pendientes en el outbox antes: $antes"

    Write-Host '== RabbitMQ detenido'
    Invoke-Compose stop rabbitmq

    Write-Host "== $Ventas ventas en $viaje con RabbitMQ caido"
    $ok = 0; $estados = @{}; $ids = @()
    foreach ($a in $libres) {
        $cuerpo = @{ viajeId = $viaje; asiento = $a.numero; cliente = 'Prueba RabbitMQ caido' } | ConvertTo-Json
        $r = Invoke-WebRequest -Method Post "$Url/api/reservas" -Body $cuerpo -ContentType 'application/json' -UseBasicParsing
        $id = ($r.Content | ConvertFrom-Json).id
        $c = Invoke-WebRequest -Method Post "$Url/api/reservas/$id/confirmacion" -UseBasicParsing
        $estados["$($r.StatusCode)/$($c.StatusCode)"] = 1 + [int]$estados["$($r.StatusCode)/$($c.StatusCode)"]
        if ($r.StatusCode -eq 201 -and $c.StatusCode -eq 200) { $ok++; $ids += $id }
    }
    Write-Host "   Retener/confirmar: $(($estados.GetEnumerator() | ForEach-Object { "$($_.Name) x$($_.Value)" }) -join ', ')"
    $durante = [int](Invoke-Sql 'SELECT count(*) FROM evento_outbox WHERE publicado_en IS NULL')
    $error1 = Invoke-Sql "SELECT left(max(ultimo_error), 90) FROM evento_outbox WHERE publicado_en IS NULL"
    Write-Host "   Pendientes en el outbox: $durante (se esperaban $($antes + $ok))"
    Write-Host "   Ultimo error registrado: $error1"
    Write-Host "   Salud de las instancias: reservas-1=$(Get-Salud 'reservas-1'), reservas-2=$(Get-Salud 'reservas-2')"

    Write-Host '== RabbitMQ de vuelta'
    $t0 = Get-Date
    Invoke-Compose start rabbitmq
    $restantes = $durante
    for ($i = 0; $i -lt 90 -and $restantes -gt 0; $i++) {
        Start-Sleep -Seconds 1
        $restantes = [int](Invoke-Sql 'SELECT count(*) FROM evento_outbox WHERE publicado_en IS NULL')
    }
    $segundos = [int]((Get-Date) - $t0).TotalSeconds
    Write-Host "   Pendientes: $restantes, $segundos s despues de iniciar RabbitMQ"
    $listaIds = ($ids | ForEach-Object { "'$_'" }) -join ','
    $publicados = Invoke-Sql "SELECT count(*) FROM evento_outbox WHERE agregado_id IN ($listaIds) AND publicado_en IS NOT NULL"
    Write-Host "   Eventos de esta prueba publicados: $publicados de $ok"
    $cola = (docker compose exec -T rabbitmq rabbitmqctl -q list_queues name messages | Out-String).Trim()
    Write-Host "   Colas en RabbitMQ (nombre, mensajes):"
    $cola -split "`n" | ForEach-Object { Write-Host "     $_" }

    $bien = ($ok -eq $Ventas) -and ($durante -eq $antes + $ok) -and ($restantes -eq 0) -and ([int]$publicados -eq $ok)
    if ($bien) { Write-Host 'RESULTADO: se vendio con RabbitMQ caido y ningun evento se perdio.' }
    else { Write-Host 'RESULTADO: REVISAR, el resultado no es el esperado.'; exit 1 }
} finally { Pop-Location }
