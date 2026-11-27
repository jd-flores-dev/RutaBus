@echo off
setlocal
cd /d "%~dp0"
echo Esta prueba requiere el servidor activo y un JDK 17 o superior.
java tools\ClienteConcurrente.java %*
set "RESULTADO=%ERRORLEVEL%"
pause
exit /b %RESULTADO%
