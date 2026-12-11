# RutaBus · servicio de reservas (bus-reservas) v0.5.0

Servicio Spring Boot de reservas de pasajes y laboratorio de Programación Concurrente
y Distribuida. Es una de las piezas del sistema distribuido; la guía del sistema
completo (Docker Compose, dos instancias, RabbitMQ, worker) está en el
[README de la raíz](../README.md) y en el [manual de despliegue](../docs/DESPLIEGUE.md).

Java 17 (compilación); Spring Boot 3.5.16; Maven Wrapper incluido.

## Dos modos de ejecución

| Modo | Cómo se activa | Inventario y opiniones | Para qué |
|---|---|---|---|
| **memoria** (por defecto) | `INICIAR.bat`, NetBeans o `java -jar` | En la RAM de esta JVM, con `ReentrantLock` por asiento | Una sola instancia, laboratorio, pruebas sin Docker |
| **postgres** | `SPRING_PROFILES_ACTIVE=postgres` (lo usa Docker Compose) | En PostgreSQL, con `SELECT … FOR UPDATE` por asiento | Varias instancias que comparten inventario, outbox y RabbitMQ |

En modo memoria la aplicación no necesita base de datos ni RabbitMQ: el perfil
`postgres` es el que activa DataSource, Flyway y AMQP.

## Ejecutar sin Docker (modo memoria)

Necesitas JDK 17 o superior (`java -version`). Desde esta carpeta:

~~~powershell
.\COMPILAR.bat      # pruebas y JAR en ejecutable\bus-reservas-0.5.0.jar
.\INICIAR.bat       # deja la consola abierta
~~~

Espera "Started ReservasApplication" y abre:

- Viajes: http://127.0.0.1:8080
- Laboratorio: http://127.0.0.1:8080/laboratorio.html
- Comprobación de versión, instancia e hilo: http://127.0.0.1:8080/hola

No se puede usar a la vez que el sistema de Docker Compose: ambos usan el puerto 8080.
En Linux o macOS: `./iniciar.sh`.

## Abrir y ejecutar en NetBeans

1. File → Open Project (Ctrl+Shift+O) y selecciona esta carpeta (la que contiene pom.xml).
2. Espera que Maven resuelva las dependencias; necesita internet la primera vez.
3. Source Packages → pe.edu.reservas → ReservasApplication.java → Run File.
4. En Windows, si el usuario tiene espacios en el nombre, agrega en
   Properties → Run → VM Options: `-Djdk.net.unixdomain.tmpdir=C:\Users\Public`
   (ver la sección de Windows más abajo).

Si aparece [unloadable], ejecuta `.\mvnw.cmd -U clean verify` desde esta carpeta y
revisa los errores reales. No cambies versiones de dependencias sin diagnóstico.

## Laboratorio de concurrencia

El portal de viajes conserva destinos, empresas, servicios, horarios, precios,
recorrido esquemático, asientos y opiniones. La nueva parte técnica está en
laboratorio.html y en el paquete pe.edu.reservas.laboratorio.

| Foto del profesor, adaptada al bus | Demostración implementada |
|---|---|
| Reserva simultánea y corrección | Dos aceptaciones en una variante vulnerable con intercalado forzado; una retención y un conflicto con el inventario protegido |
| Interbloqueo y corrección | Ciclo real detectado por ThreadMXBean; limpieza mediante interrupción; orden común y tryLock(timeout) |
| Pool de hilos | Las mismas 12 tareas secuenciales y con ExecutorService de 3 trabajadores |
| Ventanillas limitadas | 10 clientes, Semaphore(3), pico de atenciones y devolución de permisos |
| Proceso por etapas | 3 pasajeros, 3 etapas y CyclicBarrier reutilizada entre etapas |
| Patrón adicional del curso | Productor-Consumidor con ArrayBlockingQueue de capacidad 3 y 2 consumidores |

Cada ejecución devuelve identificación, fecha, métricas, eventos, hilos,
duración y referencias a las clases y métodos. "Resultado esperado" significa
que el escenario reprodujo y comprobó sus condiciones, incluido el error
intencional de la variante vulnerable.

Los ejemplos son simulaciones acotadas. No modifican el inventario del portal,
no envían correos ni realizan cobros. Un semáforo independiente permite ejecutar
un solo experimento por servidor; otro intento simultáneo devuelve HTTP 429.
La navegación y las reservas del portal siguen disponibles.

## Cómo probar y guardar evidencias

### Desde el navegador

Abre laboratorio.html y pulsa cada tarjeta o "Ejecutar las seis demostraciones".
Revisa la secuencia de eventos y descarga la evidencia JSON.
Los resultados visibles se conservan mientras esa página siga abierta, hasta 30.
El botón de limpiar elimina ese historial de la página, no las reservas.

### Desde otro proceso Java

Mantén abierto el servidor y ejecuta:

~~~powershell
.\PRUEBAS_LABORATORIO.bat
~~~

Envía seis solicitudes HTTP y guarda un JSON completo en evidencias.
El comando equivalente es java tools/ClienteLaboratorio.java.

Para probar el inventario real del servidor:

~~~powershell
.\PRUEBA_CONCURRENCIA.bat
~~~

Envía 100 solicitudes al asiento 20 de LIM-ICA-01 usando 16 trabajadores cliente.
Con ese asiento inicialmente libre, espera una respuesta 201, 99 respuestas 409
y cero errores adicionales. El cliente cancela solo la retención que él creó.
Si todas son 409, el asiento ya estaba ocupado: esa ejecución no demuestra
exclusividad sobre un asiento libre.

100 solicitudes no significa 100 hilos ni inicio exactamente simultáneo.
Tomcat tiene un máximo configurado de 20 hilos HTTP.
Las respuestas por segundo incluyen conflictos y no representan ventas por segundo.

## Compilar y probar

~~~powershell
.\mvnw.cmd clean verify
~~~

Para actualizar también el ejecutable usado por INICIAR.bat:

~~~powershell
.\COMPILAR.bat
~~~

El JAR incluido y las clases que ejecuta NetBeans son formas distintas de
arrancar el mismo proyecto. Si modificas fuentes y luego usas INICIAR.bat,
debes recompilar para actualizar su JAR.

Las pruebas validan reservas, vencimiento, confirmación idempotente, catálogo,
opiniones, API y laboratorio. Se comprueba que el deadlock se detecta y limpia,
que las barreras impiden avanzar antes de tiempo y que el laboratorio conserva
las reservas de los viajeros. Los resultados de la entrega están en
docs/VERIFICACION.md y evidencias.

## Arquitectura y reglas principales

Un backend Spring Boot con Tomcat integrado sirve HTML/CSS/JavaScript y una
API HTTP JSON. El servidor es un proceso Java; navegador y clientes de carga
son procesos independientes.

En modo memoria, el inventario usa ConcurrentHashMap y un ReentrantLock por viaje/asiento;
en modo postgres, la fila del asiento bloqueada con SELECT … FOR UPDATE.
Comprobar y asignar se ejecutan dentro de la misma sección crítica.
Las retenciones duran 120 segundos por defecto; no se mantiene un lock
adquirido durante esos dos minutos. El estado se comprueba al operar y con
una tarea periódica de vencimiento.

Estados de asiento: DISPONIBLE, RETENIDO, VENDIDO.
Estados de reserva: RETENIDA, CONFIRMADA, CANCELADA, EXPIRADA.
Solo se cancela una retención vigente; no se implementan devoluciones de ventas.
Repetir una confirmación conserva la misma reserva confirmada.

El semáforo de atenciones de la aplicación ahora tiene 3 permisos por defecto.
No se espera el pago simulado manteniendo el lock de un asiento.

## Catálogo de muestra

- Ocho destinos desde Lima: Ica, Arequipa, Cusco, Trujillo, Chiclayo, Piura,
  Huaraz y Cajamarca.
- Tres empresas ficticias: BrisaRuta, AlturaBus y CostaNexo.
- Semi cama: 48 asientos; Cama: 36; Suite: 24.
- 504 salidas: 8 destinos × 3 empresas × 3 servicios × 7 fechas.
- Tarifas, comodidades y horarios ilustrativos; llegada con fecha.
- Recorrido SVG referencial, sin GPS ni cálculo vial.
- Opiniones con 1–5 estrellas, editables por identificador de navegador.

Una opinión no acredita una compra ni verifica la identidad del autor.
El navegador actualiza asientos mediante consultas periódicas, sin WebSocket.

## Opciones de ejecución

Si 8080 está ocupado, detén primero el servidor anterior o usa otro puerto:

~~~powershell
.\INICIAR.bat --server.port=8081
.\PRUEBAS_LABORATORIO.bat http://127.0.0.1:8081
.\PRUEBA_CONCURRENCIA.bat http://127.0.0.1:8081
~~~

Retención corta para pruebas o cambio de capacidad de atención:

~~~powershell
.\INICIAR.bat --reservas.retencion-segundos=10
.\INICIAR.bat --reservas.pagos-simultaneos=1
~~~

Las dos líneas anteriores son alternativas: ejecuta solo un servidor por puerto.
El escenario didáctico del semáforo siempre usa 10 clientes y 3 puestos, con
independencia de la configuración del servicio del portal.

## Prueba posterior en red local

1. Inicia con .\INICIAR.bat --server.address=0.0.0.0: la web (8080) y los sockets (5000) escuchan en la red.
2. Ejecuta ..\scripts\abrir-red-local.ps1: muestra la IPv4, revisa el perfil de red y crea las reglas del
   firewall solo para redes privadas (ver docs\DESPLIEGUE.md, sección 8).
3. Otra PC de la misma red abre http://IP-DEL-SERVIDOR:8080/hola, o el cliente de escritorio con esa IP.
4. Todas las PCs usan ese mismo servidor para competir por el mismo inventario.
5. Comprueba las reglas de acceso con el responsable del laboratorio si hay bloqueo.
6. Al terminar, ..\scripts\cerrar-red-local.ps1 quita las reglas.

0.0.0.0 es la dirección de escucha, no la URL del cliente.
127.0.0.1 siempre se refiere al equipo donde se abre.
No desactives protecciones ni abras puertos del router.

## Windows: "Unable to establish loopback connection"

En Windows, Java crea un socket interno en la carpeta temporal del usuario.
Si esa ruta tiene espacios (por ejemplo C:\Users\NOMBRE APELLIDO), el servidor
no arranca ("Unable to start embedded Tomcat server") y las pruebas de API
fallan con "Unable to establish loopback connection". Ocurre con JDK 22 y 24.

Ya está resuelto en:

- .\mvnw.cmd y COMPILAR.bat: un perfil de Windows en pom.xml.
- INICIAR.bat, PRUEBA_CONCURRENCIA.bat y PRUEBAS_LABORATORIO.bat.

Si ejecutas Java a mano o desde NetBeans, agrega esta opción de la JVM.
En NetBeans: Properties → Run → VM Options.

~~~powershell
java "-Djdk.net.unixdomain.tmpdir=$env:PUBLIC" tools\ClienteConcurrente.java
~~~

En Linux, macOS y Docker no hace falta.

## Qué agrega la versión 0.5.0 (cliente-servidor en red)

- Servidor de sockets TCP en el puerto 5000 (`pe.edu.reservas.sockets`). Por él se opera igual que por
  REST y se reciben avisos en vivo (`ASIENTO_CAMBIO`) de los viajes suscritos. Protocolo:
  [docs/PROTOCOLO-SOCKETS.md](../docs/PROTOCOLO-SOCKETS.md).
- `EscuchaPostgres`: con `LISTEN/NOTIFY`, un cambio hecho en una instancia llega a los clientes de la otra.
- Swagger UI en `/swagger-ui.html` y descripción OpenAPI en `/v3/api-docs`.
- En modo memoria, `--server.address=0.0.0.0` expone también los sockets a la red local.
- Cliente Swing para otra PC: [cliente-escritorio](../cliente-escritorio/README.md).

## Qué agrega la versión 0.4.0 (modo postgres)

- `InventarioPostgres`: el lock por asiento es `SELECT … FOR UPDATE`; un índice único
  parcial impide dos reservas activas por asiento aunque fallara el código Java.
- `OpinionesPostgres`: una opinión por navegador con `INSERT … ON CONFLICT`.
- Outbox: la confirmación y su evento `ReservaConfirmada` se guardan en la misma transacción;
  `PublicadorOutbox` los envía a RabbitMQ con confirmación del broker.
- `/hola` y la cabecera `X-Instancia` dicen qué instancia respondió detrás de Nginx.
- Un fallo de base de datos responde 503 `BD_NO_DISPONIBLE`, nunca un 500 genérico.

Pruebas: `.\mvnw.cmd clean verify` (33, sin Docker) y `.\mvnw.cmd clean verify -Pintegracion`
(además 40 *IT con PostgreSQL y RabbitMQ reales mediante Testcontainers).

## Límites

No hay autenticación ni autorización por cuenta: conocer el UUID de una reserva
permite operar sobre ella. No hay pagos reales. En modo memoria, reiniciar borra
reservas y opiniones, y los locks de una JVM no coordinan a otra instancia; para eso
existe el modo postgres. Los sockets TCP van en texto plano (sin TLS), pensados para una
red local de confianza. No están implementados modelo actor, livelock, gRPC, sockets UDP,
Saga, Event Sourcing ni Service Discovery.

## Documentación

- Estudio y sustentación del laboratorio: docs/LABORATORIO.md.
- Componentes, capas y reglas: docs/ARQUITECTURA.md.
- Rutas y cuerpos JSON: docs/API.md (y Swagger UI con el servidor levantado).
- Protocolo de sockets del puerto 5000: ../docs/PROTOCOLO-SOCKETS.md.
- Resultados ejecutados: docs/VERIFICACION.md y evidencias/.
