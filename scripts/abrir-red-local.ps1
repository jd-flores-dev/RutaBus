# RutaBus - prepara esta PC (el SERVIDOR) para que otras PCs de la red local se conecten.
#
#   .\scripts\abrir-red-local.ps1                 revisa y, si falta, crea las reglas del firewall
#   .\scripts\abrir-red-local.ps1 -SoloRevisar    solo diagnostico: no cambia nada
#   .\scripts\abrir-red-local.ps1 -Confirmar      crea las reglas sin preguntar (Windows igual pide permiso)
#
# Que hace:
#   1. Muestra la IPv4 de esta PC en la red local (la que escriben los clientes).
#   2. Avisa si el perfil de red de Windows es Publico y explica como cambiarlo (no lo cambia).
#   3. Comprueba que el servidor escuche en la red (8080 web/API y 5000 sockets), y que
#      PostgreSQL (5432) y la consola de RabbitMQ (15672) sigan solo en esta PC.
#   4. Crea, si no existen, reglas de ENTRADA para TCP 8080 y 5000 SOLO en el perfil Privado
#      (grupo "RutaBus"). Necesita permisos de administrador: pregunta antes y Windows muestra su aviso.
#   5. Imprime lo que deben escribir las PCs cliente.
# Para deshacerlo: .\scripts\cerrar-red-local.ps1

param(
    [switch] $SoloRevisar,
    [switch] $Confirmar,
    [int[]] $Puertos = @(8080, 5000),
    # Uso interno: la copia que se relanza como administrador solo crea las reglas.
    [switch] $SoloReglas,
    [string] $PuertosTexto
)

$ErrorActionPreference = 'Stop'
$grupo = 'RutaBus'
$privados = @(5432, 15672)   # Nunca deben quedar expuestos a la red.

function Write-Titulo([string] $texto) { Write-Host ''; Write-Host "== $texto" -ForegroundColor Cyan }
function Write-Bien([string] $texto)   { Write-Host "  [OK]    $texto" -ForegroundColor Green }
function Write-Aviso([string] $texto)  { Write-Host "  [AVISO] $texto" -ForegroundColor Yellow }
function Write-Mal([string] $texto)    { Write-Host "  [FALTA] $texto" -ForegroundColor Red }
function Write-Nota([string] $texto)   { Write-Host "          $texto" }

function Test-Administrador {
    $yo = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
    $yo.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Get-NombreRegla([int] $puerto) { "RutaBus - TCP $puerto (red privada)" }

# Una regla es correcta si permite la entrada TCP de ese puerto, esta activa y SOLO en el perfil Privado.
function Test-ReglaCorrecta([int] $puerto) {
    $reglas = @(Get-NetFirewallRule -Group $grupo -ErrorAction SilentlyContinue |
        Where-Object { $_.DisplayName -eq (Get-NombreRegla $puerto) })
    foreach ($r in $reglas) {
        $filtro = $r | Get-NetFirewallPortFilter
        if ($r.Enabled -eq 'True' -and $r.Direction -eq 'Inbound' -and $r.Action -eq 'Allow' -and
            "$($r.Profile)" -eq 'Private' -and $filtro.Protocol -eq 'TCP' -and "$($filtro.LocalPort)" -eq "$puerto") {
            return $true
        }
    }
    return $false
}

function New-ReglasRutaBus {
    foreach ($puerto in $Puertos) {
        if (Test-ReglaCorrecta $puerto) { Write-Bien "La regla para TCP $puerto ya existia."; continue }
        # Si habia una con el mismo nombre pero mal configurada, se reemplaza.
        Get-NetFirewallRule -Group $grupo -ErrorAction SilentlyContinue |
            Where-Object { $_.DisplayName -eq (Get-NombreRegla $puerto) } | Remove-NetFirewallRule
        New-NetFirewallRule -DisplayName (Get-NombreRegla $puerto) -Group $grupo -Direction Inbound `
            -Protocol TCP -LocalPort $puerto -Profile Private -Action Allow `
            -Description 'RutaBus: entrada desde la red local (solo redes privadas). Se quita con scripts\cerrar-red-local.ps1.' | Out-Null
        Write-Bien "Regla creada: entrada TCP $puerto, solo perfil Privado."
    }
}

# --- Copia elevada: solo crea las reglas y termina -------------------------------------------
if ($SoloReglas) {
    if ($PuertosTexto) { $Puertos = @($PuertosTexto -split ',' | ForEach-Object { [int] $_ }) }
    try { New-ReglasRutaBus } catch { Write-Mal "No se pudieron crear las reglas: $($_.Exception.Message)" }
    Start-Sleep -Seconds 3
    exit
}

# --- Que escucha en cada puerto ---------------------------------------------------------------
function Get-Escucha([int] $puerto) {
    @(Get-NetTCPConnection -State Listen -LocalPort $puerto -ErrorAction SilentlyContinue | ForEach-Object {
        $proceso = (Get-Process -Id $_.OwningProcess -ErrorAction SilentlyContinue).ProcessName
        [pscustomobject]@{ Direccion = $_.LocalAddress; Proceso = $proceso }
    } | Sort-Object Direccion -Unique)
}
function Test-EnLaRed($escuchas) {
    @($escuchas | Where-Object { $_.Direccion -notin @('127.0.0.1', '::1') }).Count -gt 0
}
function Format-Escucha($escuchas) {
    ($escuchas | ForEach-Object { "$($_.Direccion) ($($_.Proceso))" }) -join ', '
}

$hayProblemas = $false

# 1. IPv4 en la red local --------------------------------------------------------------------
Write-Titulo 'IPv4 de esta PC en la red local'
$adaptadores = @(Get-NetIPConfiguration | Where-Object {
        $_.IPv4DefaultGateway -and $_.NetAdapter.Status -eq 'Up' -and
        $_.InterfaceAlias -notmatch 'vEthernet|WSL|Docker|Loopback|VirtualBox|VMware|Hyper-V'
    } | ForEach-Object {
        [pscustomobject]@{
            Interfaz = $_.InterfaceAlias
            Indice   = $_.InterfaceIndex
            IPv4     = @($_.IPv4Address | Where-Object { $_.IPAddress -notlike '169.254.*' })[0].IPAddress
        }
    } | Where-Object { $_.IPv4 })
if ($adaptadores.Count -eq 0) {
    Write-Mal 'No hay ninguna red conectada (Wi-Fi o cable con puerta de enlace).'
    Write-Nota 'Conectate a la misma red que las PCs cliente: el hotspot de un celular sirve.'
    exit 1
}
foreach ($a in $adaptadores) { Write-Bien "$($a.Interfaz): $($a.IPv4)" }

# 2. Perfil de red ---------------------------------------------------------------------------
Write-Titulo 'Perfil de red de Windows'
foreach ($a in $adaptadores) {
    $perfil = Get-NetConnectionProfile -InterfaceIndex $a.Indice -ErrorAction SilentlyContinue
    $categoria = "$($perfil.NetworkCategory)"
    switch ($categoria) {
        'Private' { Write-Bien "$($a.Interfaz): Privada. Las reglas de RutaBus aplican aqui." }
        'Public' {
            $hayProblemas = $true
            Write-Aviso "$($a.Interfaz): Publica. Las reglas de RutaBus (solo redes privadas) NO aplican: los clientes no podran entrar."
            Write-Nota 'Cambiala a Privada SOLO si confias en esta red (tu casa, tu hotspot, el router del grupo):'
            Write-Nota '  Configuracion > Red e Internet > Wi-Fi (o Ethernet) > propiedades de la red > Red privada'
            Write-Nota '  o, en una PowerShell como administrador:'
            Write-Nota "    Set-NetConnectionProfile -InterfaceIndex $($a.Indice) -NetworkCategory Private"
            Write-Nota 'Este script no lo cambia por ti.'
        }
        'DomainAuthenticated' {
            $hayProblemas = $true
            Write-Aviso "$($a.Interfaz): red de dominio (institucional). Las reglas son solo para redes privadas."
            Write-Nota 'Consulta al responsable de la red; o usa el hotspot de un celular o un router propio.'
        }
        default { Write-Aviso "$($a.Interfaz): perfil desconocido ($categoria)." }
    }
}

# 3. Servidor escuchando en la red -----------------------------------------------------------
Write-Titulo 'Servidor de RutaBus'
foreach ($puerto in $Puertos) {
    $escuchas = @(Get-Escucha $puerto)
    $nombre = if ($puerto -eq $Puertos[0]) { 'web y API REST' } else { 'sockets TCP' }
    if ($escuchas.Count -eq 0) {
        $hayProblemas = $true
        Write-Mal "Nada escucha en el puerto $puerto ($nombre). Levanta el servidor:"
        Write-Nota 'Docker: docker compose up -d --wait   |   modo memoria: bus-reservas\INICIAR.bat --server.address=0.0.0.0'
    } elseif (Test-EnLaRed $escuchas) {
        Write-Bien "Puerto $puerto ($nombre) escucha en la red: $(Format-Escucha $escuchas)"
    } else {
        $hayProblemas = $true
        Write-Mal "Puerto $puerto ($nombre) escucha solo en esta PC: $(Format-Escucha $escuchas)"
        Write-Nota 'Docker: pon HTTP_ESCUCHA=0.0.0.0 en .env y ejecuta: docker compose up -d --wait'
        Write-Nota 'Modo memoria: cierra INICIAR.bat y abrelo con: bus-reservas\INICIAR.bat --server.address=0.0.0.0'
    }
}
foreach ($puerto in $privados) {
    $escuchas = @(Get-Escucha $puerto)
    if ($escuchas.Count -gt 0 -and (Test-EnLaRed $escuchas)) {
        $hayProblemas = $true
        Write-Aviso "El puerto $puerto escucha en la red: $(Format-Escucha $escuchas). Debe quedar solo en 127.0.0.1."
        Write-Nota 'docker-compose.yml lo publica en 127.0.0.1; si es otro programa (un PostgreSQL instalado), revisalo.'
    } elseif ($escuchas.Count -gt 0) {
        Write-Bien "Puerto $puerto sigue solo en esta PC ($(Format-Escucha $escuchas))."
    }
}

# 4. Firewall --------------------------------------------------------------------------------
Write-Titulo 'Firewall de Windows (entrada solo en redes privadas)'
$faltan = @($Puertos | Where-Object { -not (Test-ReglaCorrecta $_) })
foreach ($puerto in $Puertos) {
    if ($faltan -contains $puerto) { Write-Mal "Falta la regla de entrada para TCP $puerto." }
    else { Write-Bien "Regla de entrada para TCP $puerto (solo perfil Privado)." }
}
# Una regla de BLOQUEO gana a cualquier permiso. Windows la crea si alguna vez se pulso "Cancelar"
# en su aviso cuando Java o Docker empezaron a escuchar en la red. Solo importan las que alcanzan al
# perfil Privado (donde aplican las reglas de RutaBus).
$bloqueos = @(Get-NetFirewallApplicationFilter -All -ErrorAction SilentlyContinue |
    Where-Object { $_.Program -match '\\(java|javaw|com\.docker\.backend|wslrelay)\.exe$' } | ForEach-Object {
        $programa = $_.Program
        $_ | Get-NetFirewallRule -ErrorAction SilentlyContinue |
            Where-Object { $_.Enabled -eq 'True' -and $_.Direction -eq 'Inbound' -and $_.Action -eq 'Block' -and
                           "$($_.Profile)" -match 'Private|Any' } |
            ForEach-Object { [pscustomobject]@{ Nombre = $_.DisplayName; Perfil = "$($_.Profile)"; Programa = $programa } }
    } | Sort-Object Nombre, Perfil, Programa -Unique)
foreach ($b in $bloqueos) {
    $hayProblemas = $true
    Write-Aviso "Regla de bloqueo de entrada '$($b.Nombre)' (perfil $($b.Perfil)) para $($b.Programa). Gana a las reglas de RutaBus."
    Write-Nota 'Desactivala en: Firewall de Windows Defender > Configuracion avanzada > Reglas de entrada.'
}

if ($faltan.Count -gt 0 -and -not $SoloRevisar) {
    Write-Host ''
    Write-Host 'Para crear las reglas que faltan se necesitan permisos de administrador. Se agregaran:'
    foreach ($puerto in $faltan) { Write-Host "  - Entrada TCP $puerto permitida, solo en redes PRIVADAS (grupo '$grupo')." }
    Write-Host 'No se abre ningun otro puerto ni se cambia el perfil de red. Se quitan con scripts\cerrar-red-local.ps1.'
    $seguir = $Confirmar
    if (-not $seguir) { $seguir = (Read-Host 'Crear las reglas ahora? [S/N]') -match '^[sS]' }
    if ($seguir) {
        try {
            if (Test-Administrador) {
                New-ReglasRutaBus
            } else {
                Write-Host 'Windows te pedira permiso de administrador...'
                $argumentos = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$PSCommandPath`"",
                    '-SoloReglas', '-PuertosTexto', ($Puertos -join ','))
                Start-Process powershell.exe -Verb RunAs -ArgumentList $argumentos -Wait
            }
        } catch {
            Write-Mal "No se crearon las reglas: $($_.Exception.Message)"
        }
        $faltan = @($Puertos | Where-Object { -not (Test-ReglaCorrecta $_) })
        if ($faltan.Count -eq 0) { Write-Bien 'Reglas listas.' }
        else { Write-Mal "Siguen faltando reglas para: $($faltan -join ', ')." }
    } else {
        Write-Nota 'No se cambio nada.'
    }
}
if ($faltan.Count -gt 0) { $hayProblemas = $true }

# 5. Prueba desde esta misma PC (comprueba la escucha; el firewall solo se prueba desde otra PC) ---
Write-Titulo 'Prueba de conexion a la IP de la red (desde esta misma PC)'
foreach ($a in $adaptadores) {
    foreach ($puerto in $Puertos) {
        if (@(Get-Escucha $puerto).Count -eq 0) { continue } # Ya se informo arriba.
        $cliente = New-Object Net.Sockets.TcpClient
        try {
            $intento = $cliente.BeginConnect($a.IPv4, $puerto, $null, $null)
            if ($intento.AsyncWaitHandle.WaitOne(1500) -and $cliente.Connected) { Write-Bien "$($a.IPv4):$puerto responde." }
            else { $hayProblemas = $true; Write-Mal "$($a.IPv4):$puerto no responde." }
        } catch { $hayProblemas = $true; Write-Mal "$($a.IPv4):$puerto no responde." }
        finally { $cliente.Close() }
    }
}
Write-Nota 'Esta prueba no pasa por el firewall: la definitiva es desde otra PC (ver abajo).'

# 6. Lo que escriben los clientes ------------------------------------------------------------
$ip = $adaptadores[0].IPv4
Write-Titulo 'En cada PC cliente (misma red)'
Write-Host "  Cliente de escritorio:  INICIAR-CLIENTE.bat $ip"
Write-Host "                          (o en la pantalla de conexion: servidor $ip, puertos $($Puertos -join ' y '))"
Write-Host "  Navegador o celular:    http://$($ip):$($Puertos[0])"
Write-Host "  Probar los puertos:     Test-NetConnection $ip -Port $($Puertos[1])"
if ($adaptadores.Count -gt 1) { Write-Nota "Hay varias redes: usa la IP de la red en la que esten los clientes." }
Write-Host ''
if ($hayProblemas) {
    Write-Host 'Hay avisos arriba: resuelvelos y vuelve a ejecutar este script.' -ForegroundColor Yellow
    Write-Host 'Si todo esta bien y aun asi no conectan, la red Wi-Fi puede aislar a los equipos (comun en la universidad):'
    Write-Host 'usa el hotspot de un celular o un router propio. Ver docs\DESPLIEGUE.md, seccion 8.'
} else {
    Write-Host 'Todo listo para recibir clientes de la red local.' -ForegroundColor Green
}
