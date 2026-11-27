@echo off
setlocal
cd /d "%~dp0"
echo El servidor debe estar activo. Se ejecutaran seis demostraciones por HTTP.
rem Evita "Unable to establish loopback connection" si %TEMP% tiene espacios (ver pom.xml).
set "JAVA_SOCKET_OPT="
if defined PUBLIC set JAVA_SOCKET_OPT="-Djdk.net.unixdomain.tmpdir=%PUBLIC%"
java %JAVA_SOCKET_OPT% tools\ClienteLaboratorio.java %*
set "RESULTADO=%ERRORLEVEL%"
pause
exit /b %RESULTADO%
