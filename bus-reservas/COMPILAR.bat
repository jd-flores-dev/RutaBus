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
copy /y "target\bus-reservas-0.3.0.jar" "ejecutable\bus-reservas-0.3.0.jar" >nul
echo Compilacion y pruebas correctas. Ya puedes ejecutar INICIAR.bat.
pause
