# RutaBus v0.3.0

Proyecto Java de reservas concurrentes de pasajes y laboratorio de Programación
Concurrente y Distribuida. Incluye código completo, pruebas, Maven Wrapper,
instrucciones y un JAR ejecutable en ejecutable/bus-reservas-0.3.0.jar.

Java 17 como versión de compilación; Spring Boot 3.5.16; Maven 3.9.11.
No requiere instalar Node, XAMPP ni un servidor Tomcat independiente.

## Actualizar desde v0.2.0

1. Conserva tu carpeta anterior como respaldo y detén su servidor.
2. Extrae el nuevo ZIP completo en otra carpeta. No mezcles archivos ni JAR.
3. Abre el nuevo INICIAR.bat o importa la nueva carpeta con pom.xml en NetBeans.
4. Usa solo una forma de arranque a la vez para evitar ocupar dos veces 8080.
5. Comprueba en /hola que version es 0.3.0. Recarga la web con Ctrl+F5 si hace falta.

Las reservas y opiniones de la versión anterior no se transfieren: viven en RAM.
Los cambios locales que hayas hecho por tu cuenta deben conservarse en el respaldo.

## Ejecutar con el JAR incluido

Necesitas JDK 17 o superior. Comprueba java -version en una consola.

Desde la carpeta bus-reservas:

~~~powershell
.\INICIAR.bat
~~~

También funciona con doble clic. Conserva abierta su consola.
Espera Started ReservasApplication y abre:

- Viajes: http://127.0.0.1:8080
- Laboratorio: http://127.0.0.1:8080/laboratorio.html
- Comprobación de versión e hilo: http://127.0.0.1:8080/hola

En Linux/macOS:

~~~bash
./iniciar.sh
~~~

## Abrir y ejecutar en NetBeans

1. Cierra el proyecto anterior en el IDE.
2. File → Open Project (Ctrl+Shift+O).
3. Selecciona la nueva carpeta bus-reservas que contiene pom.xml.
4. Espera que Maven resuelva las dependencias; necesita internet la primera vez.
5. Source Packages → pe.edu.reservas → ReservasApplication.java → Run File.
6. Abre el navegador. La salida de NetBeans permanece activa mientras sirve la web.

Si aparece [unloadable], ejecuta .\mvnw.cmd -U clean verify desde esa carpeta y
revisa los errores reales. No cambies versiones de dependencias sin diagnóstico.

## Qué incorpora esta tercera versión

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

El inventario usa ConcurrentHashMap y un ReentrantLock por viaje/asiento.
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

1. Inicia con .\INICIAR.bat --server.address=0.0.0.0.
2. Consulta la IPv4 del servidor con ipconfig.
3. Otra PC de la misma red abre http://IP-DEL-SERVIDOR:8080/hola.
4. Todas las PCs usan ese mismo servidor para competir por el mismo inventario.
5. Comprueba las reglas de acceso con el responsable del laboratorio si hay bloqueo.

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

## Lo que sigue pendiente

Esta versión cubre los cinco escenarios de la fotografía y añade el patrón de
cola y una comparación local de tiempos. No representa la entrega final completa
ni acredita por sí sola todas las exigencias de los PDFs del curso.

Pendiente: PostgreSQL, transacciones entre procesos servidor, RabbitMQ,
notificaciones independientes, outbox, tolerancia a fallos distribuida y
evidencia desde distintas PCs. No están implementados modelo actor, una
demostración de livelock, gRPC, sockets TCP/UDP manuales, Saga, Event Sourcing,
Service Discovery, Load Balancing o Circuit Breaker.

No hay autenticación ni autorización por cuenta; conocer el UUID de una
reserva permite operar sobre ella. No hay pagos reales ni idempotencia de
cobros externos. Reiniciar borra reservas y opiniones.
Los locks locales no coordinan inventarios de dos servidores distintos.

## Trabajo del equipo

Maven permite abrir el mismo código en NetBeans o en otros IDEs.
El ZIP no publica un repositorio en GitHub. Se versionan pom.xml, wrappers,
src, tools, scripts y docs; .gitignore excluye compilados y el JAR incluido.

Para estudiar: docs/LABORATORIO.md.
Para componentes y límites: docs/ARQUITECTURA.md.
Para rutas y cuerpos JSON: docs/API.md.
Para resultados ejecutados: docs/VERIFICACION.md.
