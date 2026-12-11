# RutaBus - deshace scripts\abrir-red-local.ps1: quita las reglas del firewall del grupo "RutaBus".
#
#   .\scripts\cerrar-red-local.ps1               pregunta y quita las reglas (Windows pide permiso)
#   .\scripts\cerrar-red-local.ps1 -Confirmar    las quita sin preguntar (Windows igual pide permiso)
#
# No toca ninguna otra regla ni el perfil de red. Al terminar recuerda como volver a dejar el
# servidor escuchando solo en esta PC.

param(
    [switch] $Confirmar,
    # Uso interno: la copia que se relanza como administrador solo quita las reglas.
    [switch] $SoloReglas
)

$ErrorActionPreference = 'Stop'
$grupo = 'RutaBus'

function Get-ReglasRutaBus { @(Get-NetFirewallRule -Group $grupo -ErrorAction SilentlyContinue) }

if ($SoloReglas) {
    try {
        Get-ReglasRutaBus | Remove-NetFirewallRule
        Write-Host 'Reglas de RutaBus quitadas.' -ForegroundColor Green
    } catch { Write-Host "No se pudieron quitar las reglas: $($_.Exception.Message)" -ForegroundColor Red }
    Start-Sleep -Seconds 3
    exit
}

$reglas = @(Get-ReglasRutaBus)
if ($reglas.Count -eq 0) {
    Write-Host 'No hay reglas de RutaBus en el firewall: no hay nada que quitar.' -ForegroundColor Green
} else {
    Write-Host 'Se quitaran estas reglas del firewall de Windows (grupo RutaBus):'
    foreach ($r in $reglas) { Write-Host "  - $($r.DisplayName)" }
    $seguir = $Confirmar
    if (-not $seguir) { $seguir = (Read-Host 'Quitarlas ahora? [S/N]') -match '^[sS]' }
    if ($seguir) {
        $yo = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
        try {
            if ($yo.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
                $reglas | Remove-NetFirewallRule
            } else {
                Write-Host 'Windows te pedira permiso de administrador...'
                Start-Process powershell.exe -Verb RunAs -Wait -ArgumentList @(
                    '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$PSCommandPath`"", '-SoloReglas')
            }
        } catch {
            Write-Host "No se quitaron las reglas: $($_.Exception.Message)" -ForegroundColor Red
        }
        $quedan = @(Get-ReglasRutaBus)
        if ($quedan.Count -eq 0) { Write-Host 'Reglas de RutaBus quitadas.' -ForegroundColor Green }
        else { Write-Host "Quedan $($quedan.Count) reglas de RutaBus." -ForegroundColor Red }
    } else {
        Write-Host 'No se cambio nada.'
    }
}

Write-Host ''
Write-Host 'Para que el servidor vuelva a escuchar solo en esta PC:'
Write-Host '  Docker:        HTTP_ESCUCHA=127.0.0.1 en .env y luego: docker compose up -d --wait'
Write-Host '  Modo memoria:  cierra INICIAR.bat y abrelo sin --server.address'
