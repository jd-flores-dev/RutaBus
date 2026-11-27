@echo off
setlocal
cd /d "%~dp0"
echo El servidor debe estar activo. Se ejecutaran seis demostraciones por HTTP.
java tools\ClienteLaboratorio.java %*
set "RESULTADO=%ERRORLEVEL%"
pause
exit /b %RESULTADO%
