# RutaBus - registra el entorno de una prueba de rendimiento (para el informe).
#   .\scripts\registrar-entorno.ps1 -Archivo rendimiento\resultados\<fecha>\entorno.txt
# Requiere el sistema levantado (docker compose up -d --wait).
#
# Escribe dos archivos en la misma carpeta:
#   entorno.txt        PUBLICO (se versiona): equipo descrito de forma generica
#                      ("PC de pruebas (Windows, 8 hilos, 8 GB RAM)").
#   entorno-local.txt  SOLO EN ESTA PC (.gitignore): modelo de CPU, RAM exacta,
#                      version de Windows y kernel de WSL2.
# No registra nombres de usuario, nombre del equipo, rutas personales ni secretos.

param([Parameter(Mandatory = $true)] [string] $Archivo)

$ErrorActionPreference = 'Continue'
$raiz = Split-Path -Parent $PSScriptRoot
Push-Location $raiz
try {
    $l = New-Object System.Collections.Generic.List[string]
    function Add-Linea([string] $texto) { $l.Add($texto) }

    Add-Linea "Entorno de la prueba de rendimiento - RutaBus"
    Add-Linea ("Fecha: " + (Get-Date -Format 'yyyy-MM-dd HH:mm:ss zzz'))
    # La carpeta de resultados de esta misma corrida no cuenta como cambio de codigo.
    Add-Linea ("Commit: " + (git rev-parse --short HEAD) + $(if (git status --porcelain -- . ':!rendimiento/resultados') { ' (con cambios sin commit)' } else { '' }))
    Add-Linea ''

    $cpu = Get-CimInstance Win32_Processor | Select-Object -First 1
    $so = Get-CimInstance Win32_OperatingSystem
    $ramGb = [math]::Round($so.TotalVisibleMemorySize / 1MB)
    $info = docker info --format '{{.NCPU}}|{{.MemTotal}}|{{.OperatingSystem}}|{{.KernelVersion}}'
    $p = $info -split '\|'

    # Hardware exacto: solo al archivo local ignorado por git.
    $archivoLocal = Join-Path (Split-Path -Parent $Archivo) 'entorno-local.txt'
    $local = @(
        "Entorno exacto de la PC de pruebas - NO SE VERSIONA (ver .gitignore)",
        ("Fecha: " + (Get-Date -Format 'yyyy-MM-dd HH:mm:ss zzz')),
        ("CPU: $($cpu.Name.Trim()) | nucleos=$($cpu.NumberOfCores) hilos=$($cpu.NumberOfLogicalProcessors) | $($cpu.MaxClockSpeed) MHz"),
        ("RAM total: {0:N1} GB" -f ($so.TotalVisibleMemorySize / 1MB)),
        ("Sistema: $($so.Caption) $($so.Version)"),
        ("Kernel de la VM de Docker (WSL2): $($p[3])")
    )

    Add-Linea '[Equipo]'
    Add-Linea ("Equipo: PC de pruebas (Windows, $($cpu.NumberOfLogicalProcessors) hilos, $ramGb GB RAM)")
    Add-Linea ("RAM libre al iniciar: {0:N1} GB" -f ($so.FreePhysicalMemory / 1MB))
    $bateria = Get-CimInstance Win32_Battery -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($bateria) {
        $enchufada = @{1 = 'no (bateria)'; 2 = 'si'}[[int]$bateria.BatteryStatus]
        if (-not $enchufada) { $enchufada = "estado $($bateria.BatteryStatus)" }
        Add-Linea ("Conectada a la corriente: $enchufada | carga $($bateria.EstimatedChargeRemaining) %")
    } else { Add-Linea 'Conectada a la corriente: equipo sin bateria' }
    Add-Linea ("Plan de energia: " + ((powercfg /getactivescheme) -replace '^.*\(|\)\s*$', ''))
    Add-Linea ''

    Add-Linea '[Docker]'
    Add-Linea ("Docker Engine: " + (docker version --format '{{.Server.Version}}') + " | API " + (docker version --format '{{.Server.APIVersion}}'))
    Add-Linea ("VM de Docker (WSL2): CPUs=$($p[0]) | memoria={0:N2} GB | $($p[2])" -f ([double]$p[1] / 1GB))
    Add-Linea ''
    Add-Linea '[Contenedores: imagen, limites reales]'
    foreach ($id in (docker compose ps -q)) {
        $d = docker inspect $id --format '{{.Name}}|{{.Config.Image}}|{{.Image}}|{{.HostConfig.Memory}}|{{.HostConfig.NanoCpus}}'
        $c = $d -split '\|'
        Add-Linea ("{0,-24} imagen={1} ({2}) memoria={3} MB cpus={4}" -f $c[0].TrimStart('/'), $c[1], $c[2].Substring(7, 12),
            ([long]$c[3] / 1MB), ([double]$c[4] / 1e9))
    }
    Add-Linea ''

    Add-Linea '[Aplicacion]'
    Add-Linea ("Java en el contenedor: " + ((docker compose exec -T reservas-1 java -version 2>&1 | Select-Object -First 2) -join ' | '))
    Add-Linea ("JAVA_TOOL_OPTIONS: " + (docker compose exec -T reservas-1 sh -c 'echo $JAVA_TOOL_OPTIONS'))
    $heap = docker compose exec -T reservas-1 java -XX:+PrintFlagsFinal -version 2>$null | Select-String '\bMaxHeapSize\b'
    if ($heap) { Add-Linea ("Heap maximo por instancia: {0:N0} MB" -f ([long](($heap.Line.Trim() -split '\s+')[3]) / 1MB)) }
    Add-Linea 'Tomcat: server.tomcat.threads.max=20, accept-count=100 (application.properties)'
    Add-Linea 'HikariCP: maximum-pool-size=10, connection-timeout=5000 ms por instancia (application-postgres.properties)'
    Add-Linea 'Semaforo de pagos: 3 permisos por instancia, demora simulada 400 ms (reservas.pagos-simultaneos, reservas.demora-pago-ms)'
    Add-Linea 'PostgreSQL: max_connections=50, shared_buffers=128MB'
    Add-Linea ("Nginx: " + (docker compose exec -T nginx nginx -v 2>&1))
    Add-Linea ''
    Add-Linea '[Cliente de carga]'
    Add-Linea ("Java del cliente (en Windows): " + ((java -version 2>&1 | Select-Object -First 1) -join ''))
    Add-Linea 'Cliente: bus-reservas/tools/PruebaRendimiento.java, 1 hilo por usuario virtual, HTTP/1.1, timeout 10 s'
    Add-Linea 'El cliente y el sistema comparten esta misma PC: los numeros son relativos a este equipo.'

    New-Item -ItemType Directory -Force (Split-Path -Parent $Archivo) | Out-Null
    $l | Set-Content -Encoding utf8 $Archivo
    $local | Set-Content -Encoding utf8 $archivoLocal
    # Salvaguarda: si .gitignore no cubriera el archivo local, avisar en lugar de arriesgar publicarlo.
    git check-ignore -q $archivoLocal
    if ($LASTEXITCODE -ne 0) { Write-Warning "$archivoLocal NO esta en .gitignore: no lo agregues a git." }
    $l | ForEach-Object { Write-Host $_ }
    Write-Host "Datos exactos del equipo (solo local): $archivoLocal"
} finally { Pop-Location }
