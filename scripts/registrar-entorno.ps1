# RutaBus - registra el entorno de una prueba de rendimiento (para el informe).
#   .\scripts\registrar-entorno.ps1 -Archivo rendimiento\resultados\<fecha>\entorno.txt
# Requiere el sistema levantado (docker compose up -d --wait).
# No registra nombres de usuario, rutas personales ni secretos.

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

    Add-Linea '[Equipo]'
    $cpu = Get-CimInstance Win32_Processor | Select-Object -First 1
    Add-Linea ("CPU: $($cpu.Name.Trim()) | nucleos=$($cpu.NumberOfCores) hilos=$($cpu.NumberOfLogicalProcessors) | $($cpu.MaxClockSpeed) MHz")
    $so = Get-CimInstance Win32_OperatingSystem
    Add-Linea ("RAM total: {0:N1} GB | libre al iniciar: {1:N1} GB" -f ($so.TotalVisibleMemorySize / 1MB), ($so.FreePhysicalMemory / 1MB))
    Add-Linea ("Sistema: $($so.Caption) $($so.Version)")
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
    $info = docker info --format '{{.NCPU}}|{{.MemTotal}}|{{.OperatingSystem}}|{{.KernelVersion}}'
    $p = $info -split '\|'
    Add-Linea ("VM de Docker (WSL2): CPUs=$($p[0]) | memoria={0:N2} GB | $($p[2]) | kernel $($p[3])" -f ([double]$p[1] / 1GB))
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
    $l | ForEach-Object { Write-Host $_ }
} finally { Pop-Location }
