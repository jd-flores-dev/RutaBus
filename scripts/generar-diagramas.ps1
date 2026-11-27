# RutaBus - genera los diagramas UML (PNG y SVG) desde docs\diagramas\src\*.puml.
#
#   .\scripts\generar-diagramas.ps1
#
# Usa PlantUML (edicion MIT, un solo JAR) con el Java que ya tienes; no necesita Graphviz
# ni Node (layout "smetana"). La primera vez descarga el JAR de Maven Central con el Maven
# Wrapper del proyecto y comprueba su SHA-256. Queda en .herramientas\ (fuera de git).

$ErrorActionPreference = 'Stop'
$version = '1.2026.10'
$sha256 = 'B0387A5D8EDF062A288017FA1B52AA1774AE6F7E90705194EAECFF5AB8B80662'

$raiz = Split-Path -Parent $PSScriptRoot
$herramientas = Join-Path $raiz '.herramientas'
$jar = Join-Path $herramientas "plantuml-mit-$version.jar"
$fuentes = Join-Path $raiz 'docs\diagramas\src'
$salida = Join-Path $raiz 'docs\diagramas'

if (-not (Test-Path $jar)) {
    Write-Host "Descargando plantuml-mit $version de Maven Central..."
    Push-Location (Join-Path $raiz 'bus-reservas')
    try {
        & .\mvnw.cmd -B -q dependency:copy "-Dartifact=net.sourceforge.plantuml:plantuml-mit:$version" "-DoutputDirectory=$herramientas"
        if ($LASTEXITCODE -ne 0) { throw 'No se pudo descargar PlantUML.' }
    } finally { Pop-Location }
}
$real = (Get-FileHash $jar -Algorithm SHA256).Hash
if ($real -ne $sha256) {
    Remove-Item $jar
    throw "El SHA-256 de $jar no coincide (esperado $sha256, obtenido $real). Se borro el archivo."
}

# En Windows, la JVM necesita una carpeta sin espacios para su socket interno (ver README).
$opcion = "-Djdk.net.unixdomain.tmpdir=$env:PUBLIC"
$archivos = Get-ChildItem $fuentes -Filter *.puml | ForEach-Object { $_.FullName }
foreach ($formato in '-tpng', '-tsvg') {
    & java $opcion -jar $jar -charset UTF-8 -failfast2 $formato -o $salida $archivos
    if ($LASTEXITCODE -ne 0) { throw "PlantUML fallo ($formato)." }
}
Get-ChildItem $salida -File | Where-Object { $_.Extension -in '.png', '.svg' } |
    ForEach-Object { Write-Host ("{0,-34} {1,6:N0} KB" -f $_.Name, ($_.Length / 1KB)) }
