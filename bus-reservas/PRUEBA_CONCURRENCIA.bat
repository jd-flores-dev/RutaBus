@echo off
setlocal
cd /d "%~dp0"
echo Esta prueba requiere el servidor activo y un JDK 17 o superior.
rem Evita "Unable to establish loopback connection" si %TEMP% tiene espacios (ver pom.xml).
set "JAVA_SOCKET_OPT="
if defined PUBLIC set JAVA_SOCKET_OPT="-Djdk.net.unixdomain.tmpdir=%PUBLIC%"
java %JAVA_SOCKET_OPT% tools\ClienteConcurrente.java %*
set "RESULTADO=%ERRORLEVEL%"
pause
exit /b %RESULTADO%
