@echo off
setlocal
cd /d "%~dp0"
where java >nul 2>&1
if errorlevel 1 (
  echo No se encontro Java. Instala un JDK 17 o superior y vuelve a abrir la terminal.
  pause
  exit /b 1
)
if not exist "ejecutable\bus-reservas-0.3.0.jar" (
  echo Falta el ejecutable. Ejecuta COMPILAR.bat primero.
  pause
  exit /b 1
)
rem Evita "Unable to establish loopback connection" si %TEMP% tiene espacios (ver pom.xml).
set "JAVA_SOCKET_OPT="
if defined PUBLIC set JAVA_SOCKET_OPT="-Djdk.net.unixdomain.tmpdir=%PUBLIC%"
echo Abre http://127.0.0.1:8080 cuando aparezca "Started ReservasApplication".
echo Deja esta ventana abierta. Para detener: Ctrl+C.
java %JAVA_SOCKET_OPT% -jar "ejecutable\bus-reservas-0.3.0.jar" %*
pause
