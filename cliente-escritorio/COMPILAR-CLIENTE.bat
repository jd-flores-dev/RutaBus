@echo off
setlocal
cd /d "%~dp0"
call "%~dp0mvnw.cmd" clean verify
if errorlevel 1 (
  echo La compilacion o alguna prueba fallo. Revisa el mensaje anterior.
  pause
  exit /b 1
)
if not exist ejecutable mkdir ejecutable
copy /y "target\rutabus-cliente-0.5.0.jar" "ejecutable\rutabus-cliente-0.5.0.jar" >nul
echo Compilacion y pruebas correctas. Ya puedes ejecutar INICIAR-CLIENTE.bat.
echo Para otra PC copia estos dos archivos a una misma carpeta:
echo   ejecutable\rutabus-cliente-0.5.0.jar
echo   INICIAR-CLIENTE.bat
pause
