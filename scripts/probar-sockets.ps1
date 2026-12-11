# RutaBus - cliente TCP minimo para probar a mano el protocolo de sockets (puerto 5000).
#
#   .\scripts\probar-sockets.ps1                                   HOLA: que instancia atiende
#   .\scripts\probar-sockets.ps1 -Pedidos '{"comando":"VIAJES","destino":"Ica"}'
#   .\scripts\probar-sockets.ps1 -Escuchar LIM-ICA-01 -Segundos 60  muestra los avisos en vivo de un viaje
#   .\scripts\probar-sockets.ps1 -Interactivo                       escribe tu mismo cada linea JSON
#   .\scripts\probar-sockets.ps1 -Servidor 192.168.1.20             contra otra PC de la red local
#
# Envia cada pedido (una linea JSON) y muestra todo lo que llega: respuestas (OK/ERROR) y avisos
# (ASIENTO_CAMBIO, RESINCRONIZAR, ADIOS). Contesta solo el PING del servidor con PONG, como el
# cliente de escritorio. Protocolo completo: docs\PROTOCOLO-SOCKETS.md.

param(
    [string] $Servidor = '127.0.0.1',
    [int] $Puerto = 5000,
    [string[]] $Pedidos = @(),
    [string] $Escuchar,
    [int] $Segundos = 0,
    [switch] $Interactivo,
    # Muestra las lineas largas completas (por defecto se recortan a 300 caracteres).
    [switch] $Completo
)

$ErrorActionPreference = 'Stop'
if ($Pedidos.Count -eq 0 -and -not $Escuchar -and -not $Interactivo) { $Pedidos = @('{"comando":"HOLA","id":"1"}') }
if ($Escuchar) { $Pedidos += '{"comando":"SUSCRIBIR","id":"s1","viajeId":"' + $Escuchar + '"}' }
if ($Segundos -le 0) { $Segundos = if ($Escuchar) { 60 } else { 3 } }

try { $cliente = [Net.Sockets.TcpClient]::new($Servidor, $Puerto) }
catch {
    Write-Host "No se pudo conectar a $($Servidor):$Puerto : $($_.Exception.InnerException.Message)" -ForegroundColor Red
    Write-Host 'Revisa que el servidor este levantado y, desde otra PC, scripts\abrir-red-local.ps1 en el servidor.'
    exit 1
}
$flujo = $cliente.GetStream()
$utf8 = [Text.UTF8Encoding]::new($false)
$lector = [IO.StreamReader]::new($flujo, $utf8)
$escritor = [IO.StreamWriter]::new($flujo, $utf8)
$escritor.AutoFlush = $true
$escritor.NewLine = "`n"
$script:pendiente = $null
$script:cerrada = $false

function Send-Linea([string] $linea) {
    Write-Host ">> $linea" -ForegroundColor DarkCyan
    $escritor.WriteLine($linea)
}

# Muestra lo que llegue durante $milisegundos. Devuelve cuando vence el tiempo o se cierra la conexion.
function Receive-Lineas([int] $milisegundos) {
    $fin = (Get-Date).AddMilliseconds($milisegundos)
    while (-not $script:cerrada -and (Get-Date) -lt $fin) {
        if ($null -eq $script:pendiente) { $script:pendiente = $lector.ReadLineAsync() }
        if (-not $script:pendiente.Wait(100)) { continue }
        $linea = $script:pendiente.Result
        $script:pendiente = $null
        if ($null -eq $linea) { Write-Host '<< (el servidor cerro la conexion)' -ForegroundColor Yellow; $script:cerrada = $true; break }
        $color = 'Gray'
        if ($linea -match '"tipo":"OK"') { $color = 'Green' }
        elseif ($linea -match '"tipo":"ERROR"') { $color = 'Red' }
        elseif ($linea -match '"tipo":"(ASIENTO_CAMBIO|RESINCRONIZAR|ADIOS)"') { $color = 'Yellow' }
        $mostrar = if (-not $Completo -and $linea.Length -gt 300) { $linea.Substring(0, 300) + ' ...' } else { $linea }
        Write-Host "<< $mostrar" -ForegroundColor $color
        if ($linea -eq '{"tipo":"PING"}') { Send-Linea '{"comando":"PONG"}' }
    }
}

Write-Host "Conectado a $($Servidor):$Puerto" -ForegroundColor Cyan
try {
    foreach ($p in $Pedidos) { Send-Linea $p; Receive-Lineas 400 }
    if ($Interactivo) {
        Write-Host 'Escribe una linea JSON y pulsa Enter (Enter vacio: ver lo que llego; "salir": terminar).'
        Write-Host 'Ejemplo: {"comando":"ASIENTOS","id":"2","viajeId":"LIM-ICA-01"}'
        while (-not $script:cerrada) {
            $linea = Read-Host 'json'
            if ($linea -eq 'salir') { Send-Linea '{"comando":"SALIR"}'; Receive-Lineas 1000; break }
            if ($linea) { Send-Linea $linea }
            Receive-Lineas 800
        }
    } else {
        if ($Escuchar) { Write-Host "Escuchando avisos de $Escuchar durante $Segundos s (Ctrl+C para salir)..." -ForegroundColor Cyan }
        Receive-Lineas ($Segundos * 1000)
        if (-not $script:cerrada) { Send-Linea '{"comando":"SALIR"}'; Receive-Lineas 1000 }
    }
} finally {
    $cliente.Close()
}
