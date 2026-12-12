@echo off
setlocal
rem RutaBus - cliente de escritorio (PC 2). Uso: INICIAR-CLIENTE.bat [IP-del-servidor]
rem Funciona aqui (cliente-escritorio\ejecutable) o copiado a otra PC junto al .jar.
cd /d "%~dp0"
set "JAR=rutabus-cliente-0.5.0.jar"
if exist "ejecutable\%JAR%" set "JAR=ejecutable\%JAR%"
if not exist "%JAR%" (
  echo Falta %JAR%.
  echo - En la PC de desarrollo: ejecuta COMPILAR-CLIENTE.bat.
  echo - En otra PC: copia %JAR% en la misma carpeta que este archivo.
  pause
  exit /b 1
)

where java >nul 2>&1
if errorlevel 1 (
  echo No se encontro Java. Instala Java 17 o superior, por ejemplo Temurin 17:
  echo   https://adoptium.net/temurin/releases/?version=17
  echo y vuelve a abrir este archivo.
  pause
  exit /b 1
)
rem "java -version" escribe por ejemplo: openjdk version "17.0.12" 2024-07-16
set "JAVA_VERSION="
for /f "tokens=3" %%v in ('java -version 2^>^&1 ^| findstr /i "version"') do if not defined JAVA_VERSION set "JAVA_VERSION=%%~v"
for /f "delims=." %%m in ("%JAVA_VERSION%") do set "JAVA_MAYOR=%%m"
if not defined JAVA_MAYOR set "JAVA_MAYOR=0"
if %JAVA_MAYOR% LSS 17 (
  echo Se encontro Java %JAVA_VERSION%, pero el cliente necesita Java 17 o superior.
  echo Instala Temurin 17: https://adoptium.net/temurin/releases/?version=17
  pause
  exit /b 1
)

rem Evita "Unable to establish loopback connection" si %TEMP% tiene espacios (ver pom.xml).
set "JAVA_SOCKET_OPT="
if defined PUBLIC set JAVA_SOCKET_OPT="-Djdk.net.unixdomain.tmpdir=%PUBLIC%"
echo Abriendo el cliente de RutaBus (Java %JAVA_VERSION%)...
start "RutaBus" javaw %JAVA_SOCKET_OPT% -jar "%JAR%" %*
