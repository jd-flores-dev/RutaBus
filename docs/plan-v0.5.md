# Plan de RutaBus v0.5.0: arquitectura cliente-servidor en red

Este documento guarda, sin cambios, el pedido original de la versión 0.5.0. Al final, la sección
"Progreso" registra cada etapa terminada: qué cambió, cómo se verificó y su commit.

---

Vamos a hacer RutaBus v0.5.0. Lee README.md, docs/DESPLIEGUE.md, docs/SUSTENTACION.md, docker-compose.yml y despliegue/nginx/ antes de empezar.
Antes de la etapa 0, guarda este prompt completo en docs/plan-v0.5.md con una sección "Progreso" al final, y haz commit.

## OBJETIVO
El profesor pide una arquitectura cliente-servidor en red:
- PC 1 (SERVIDOR): nuestro sistema Java expone la API REST (puerto 8080, ya existe) y SOCKETS TCP (puerto 5000, nuevo).
- PC 2 (CLIENTE): un programa cliente que se conecta por la red a la IP del servidor.
Puede haber varias PCs cliente a la vez.
Demostración final: dos clientes en PCs distintas ven el mismo viaje; cuando uno aparta un asiento, el otro lo ve cambiar AL INSTANTE
por el socket, sin recargar. Si ambos intentan tomar el mismo asiento, solo uno gana (FOR UPDATE + índice único).

## REGLAS PARA TODAS LAS ETAPAS
1. Rama feature/v0.5-cliente-servidor desde main. Un commit por etapa, con mensaje en español y mi correo privado de GitHub
   (el que ya está configurado). NO hagas push, merge ni tags sin que yo lo confirme.
2. No rompas lo que ya funciona: portal web, laboratorio, modo memoria (NetBeans, sin Docker), worker, healthchecks de Docker y CI.
   Las 33 pruebas unitarias, las 40 de integración y las 4 del worker siguen en verde.
3. Hay DOS instancias detrás de Nginx en round-robin. Todo estado compartido vive en PostgreSQL o se comunica entre instancias;
   nunca solo en la memoria de una JVM. En modo memoria (una sola JVM) puede vivir en memoria.
4. Reutiliza ServicioReservas: misma sección crítica, FOR UPDATE, índice único, semáforo y outbox. Ni el socket ni el cliente
   duplican la lógica de reserva.
5. Ninguna contraseña ni clave en el repositorio: van en .env (nunca se sube) y en .env.example solo valores de ejemplo.
6. Código, comentarios, mensajes y documentación en español, con el estilo actual del proyecto.
7. En CADA etapa: primero modo plan (qué archivos tocarás y por qué), luego implementa, ejecuta las pruebas, haz commit,
   actualiza la sección "Progreso" de docs/plan-v0.5.md y DETENTE con un resumen: qué cambió, cómo lo verifico y qué comandos
   ejecuto. No sigas hasta que yo escriba "continúa".

## ETAPA 0: color del asiento propio en el mapa del portal
Al apartar un asiento sigue en azul ("Tu selección"): en bus-reservas/src/main/resources/static/app.js (línea ~185) el botón recibe
a la vez held, selected y mine, y el estilo de selected tapa al de held. La leyenda de index.html dice "Reservado" y el resto, "Apartado".
- Estados: Disponible; Tu selección (sin apartar, azul); Apartado por ti (amarillo con borde o ícono propio y el tiempo restante como
  tooltip); Apartado por otro (amarillo); Vendido (gris). Renombra "Reservado" a "Apartado" en la leyenda y el aria-label.
- No distingas los estados solo por el color; respeta los modos claro, oscuro y alto contraste. Solo presentación, sin cambiar la API.

## ETAPA 1: servidor de sockets TCP (puerto 5000)
Diseño (explícame en el plan cualquier cambio que propongas):
- En bus-reservas, un servidor TCP con ServerSocket en el puerto 5000 que arranca y se detiene con Spring (SmartLifecycle).
  Debe cerrarse limpio con docker stop.
- Concurrencia (es el corazón de esta etapa, documéntala en el código):
  * Un ExecutorService de tamaño fijo atiende las conexiones: un hilo lector por cliente.
  * Un Semaphore limita las conexiones simultáneas (configurable, por ejemplo 50). Si se supera, el servidor responde un error
    y cierra la conexión.
  * Cada cliente tiene una BlockingQueue de salida con capacidad limitada y un hilo escritor (productor-consumidor).
    Si un cliente lento llena su cola, se le desconecta sin frenar a los demás (backpressure).
  * setSoTimeout y un PING/PONG periódico detectan clientes muertos.
- Protocolo de texto: una línea JSON por mensaje, en UTF-8. Comandos:
  HOLA (versión del protocolo e instancia que atiende), VIAJES, ASIENTOS {viajeId}, RETENER {viajeId, asiento, cliente},
  CONFIRMAR {reservaId}, CANCELAR {reservaId}, SUSCRIBIR {viajeId}, DESUSCRIBIR {viajeId}, PING y SALIR.
  Respuestas: OK o ERROR, con los mismos códigos de negocio de ApiErrores (INVALIDO, NO_ENCONTRADO, CONFLICTO, SATURADO, BD_NO_DISPONIBLE).
  Mensajes que envía el servidor sin que se los pidan: ASIENTO_CAMBIO {viajeId, asiento, estado}.
  Un JSON mal formado o un comando desconocido responde ERROR FORMATO_INVALIDO y la conexión sigue abierta.
- DISTRIBUIDO: un cliente conectado a reservas-1 debe enterarse de lo que pasa en reservas-2. Cuando un asiento cambie de estado
  (retener, confirmar, cancelar, vencer, desde la web, el socket o la API), publica el cambio para que TODAS las instancias lo
  reenvíen a sus suscriptores. Propón el mecanismo: un exchange fanout de RabbitMQ con una cola exclusiva por instancia, o
  LISTEN/NOTIFY de PostgreSQL. Compara ambos en el plan. Si RabbitMQ está caído, las ventas no se detienen (como hoy con el outbox).
- Nginx: balancea el puerto 5000 entre las dos instancias con el módulo stream (TCP). Verifica que la imagen nginx:alpine lo incluya.
  Publica el 5000 con la misma variable HTTP_ESCUCHA que el 8080 (127.0.0.1 por defecto).
- En modo memoria (sin Docker), el socket también funciona, con una sola JVM.
- Pruebas: protocolo completo; JSON mal formado; límite de conexiones; cliente lento desconectado; dos clientes TCP compiten por
  el mismo asiento (1 OK y 1 CONFLICTO); y LA PRUEBA DISTRIBUIDA (un cliente suscrito a la instancia A recibe ASIENTO_CAMBIO
  cuando otro aparta un asiento por REST en la instancia B).

## ETAPA 2: cliente de escritorio en Java (la PC 2)
- Módulo nuevo cliente-escritorio/, fuera del docker-compose: una aplicación Java 17 con Swing (sin dependencias externas de
  interfaz), que se empaqueta como un .jar ejecutable con java -jar.
- Al iniciar pide la IP o nombre del servidor y los puertos (8080 y 5000 por defecto) y prueba la conexión.
- Usa el SOCKET para operar y recibir avisos en vivo; si quieres, REST para lo que no sea tiempo real. Explica la elección en el plan.
- Pantallas: lista de viajes; mapa de asientos que se actualiza solo con ASIENTO_CAMBIO; apartar con nombre del pasajero;
  confirmar o liberar con cuenta regresiva; comprobante. Indicador de conexión y de la instancia que atiende.
- Concurrencia en el cliente: un hilo lector del socket separado del hilo de Swing; las actualizaciones de pantalla van por
  SwingUtilities.invokeLater (la interfaz nunca se congela).
- Reconexión automática si el servidor se cae; al volver, se resuscribe a lo que estaba viendo.
- Mensajes claros para conflicto, servicio saturado, base de datos no disponible y servidor inalcanzable.
- Agrega el módulo a la CI y a las pruebas: protocolo del cliente contra un servidor de prueba.
- Documenta cómo ejecutarlo en otra PC (requisito: Java 17) y deja un INICIAR-CLIENTE.bat.

## ETAPA 3: acceso desde la red local
- scripts/abrir-red-local.ps1: muestra la IPv4; avisa si el perfil de red de Windows es Público y cómo cambiarlo; crea (si no existe,
  pidiendo permisos de administrador y explicando qué hace antes) reglas de firewall de entrada para TCP 8080 y 5000, solo en el
  perfil Private; imprime lo que deben escribir los clientes.
- scripts/cerrar-red-local.ps1: elimina esas reglas.
- PostgreSQL (5432) y la consola de RabbitMQ (15672) siguen solo en 127.0.0.1.
- DESPLIEGUE.md sección 8: pasos nuevos y una advertencia: el Wi-Fi de la universidad suele aislar a los clientes entre sí;
  el plan B es el hotspot de un celular o un router propio.

## ETAPA 4: documentación y versión
- README.md: sección "Arquitectura cliente-servidor" con un diagrama y capturas del cliente de escritorio.
- docs/PROTOCOLO-SOCKETS.md: todos los comandos, respuestas y ejemplos, más una prueba manual con un cliente de terminal
  (por ejemplo, Test-NetConnection o un script PowerShell).
- Documentación de la API REST con OpenAPI y Swagger UI (springdoc), para que cualquier cliente o tercero sepa cómo usarla.
- docs/SUSTENTACION.md: preguntas nuevas: diferencia entre REST y sockets; por qué un hilo por conexión dentro de un pool;
  para qué el semáforo de conexiones; qué pasa con un cliente lento; cómo se entera un cliente de la instancia A de un cambio
  hecho en la instancia B; qué pasa si el servidor se cae con clientes conectados.
- Diagramas PlantUML: despliegue en 2+ PCs, componentes con el servidor de sockets y el cliente, y secuencia de "dos clientes
  compiten por un asiento y el otro recibe el aviso". Regenera los PNG/SVG con scripts/generar-diagramas.ps1.
- Versión 0.5.0 en los pom.xml, docker-compose.yml y README. Ejecuta todas las pruebas y docker compose build.

## ETAPA 5: guion de la demostración
docs/DEMO-RED.md, con una lista de comprobación para el equipo:
- PC 1 (servidor): HTTP_ESCUCHA=0.0.0.0, docker compose up -d --wait, scripts/abrir-red-local.ps1, anotar la IP.
- PC 2 y PC 3 (clientes): INICIAR-CLIENTE.bat con la IP del servidor; también el portal web desde el navegador o un celular.
- Demostración: los dos clientes ven el mismo viaje; uno aparta un asiento y el otro lo ve cambiar al instante; los dos intentan
  el mismo asiento y solo uno gana; se apaga una instancia y los clientes se reconectan; se apaga RabbitMQ y las ventas siguen.
- Problemas frecuentes: firewall, perfil de red Público, aislamiento del Wi-Fi, IP cambiada, Java no instalado en el cliente.

## ETAPA 6 (OPCIONAL, solo si te lo pido): administrador
Panel admin.html con inicio de sesión (Spring Security, sesiones en PostgreSQL con Spring Session JDBC porque hay dos instancias,
administrador inicial desde ADMIN_USUARIO y ADMIN_CLAVE del .env): ventas del día, ocupación por salida, clientes conectados por
socket en cada instancia y estado del sistema (outbox pendiente, notificaciones, RabbitMQ).

Empieza guardando docs/plan-v0.5.md y luego la ETAPA 0 en modo plan.

---

## Progreso

| Etapa | Estado | Commit | Resumen |
|---|---|---|---|
| Plan | Hecho | `032f70c` | Rama `feature/v0.5-cliente-servidor` creada desde `main`; pedido guardado en este archivo. |
| 0. Color del asiento propio | Hecho | `d0ec133` | Ver detalle abajo. |
| 1. Servidor de sockets TCP | Hecho | `d1bc7ef` | Ver detalle abajo. |
| 2. Cliente de escritorio | Hecho | `cf4a417` | Ver detalle abajo. |
| 3. Acceso desde la red local | Hecho | `0bf5f3c` | Ver detalle abajo. |
| 4. Documentación y versión | Hecho | `237f798` | Ver detalle abajo. |
| 5. Guion de la demostración | Hecho | (commit de la etapa 5) | Ver detalle abajo. |
| 6. Administrador (opcional) | No pedida | | |

### Etapa 0: color del asiento propio

- **Causa:** `styles.css` pintaba igual `.seat.selected` y `.seat.mine` (azul), y en `app.js` un asiento podía
  llevar a la vez `held`, `selected` y `mine`.
- **Cambio:** `seatState()` en `app.js` da un solo estado por asiento. Cada estado se distingue también por la forma:
  Disponible (borde normal), Tu selección (azul con ✓), Apartado por ti (amarillo, borde azul grueso e insignia "TÚ",
  tooltip "Apartado por ti · vence en m:ss" que se actualiza cada segundo), Apartado por otro (amarillo, borde
  discontinuo) y Vendido (gris rayado, número tachado).
- **Leyenda y `aria-label`:** "Reservado" → "Apartado por otro" y "Ocupado" → "Vendido"; se agregó "Apartado por ti".
- **Accesibilidad:** el asiento propio usa `aria-disabled` en vez de `disabled`, para que reciba el foco y muestre el tooltip.
  Los colores salen de las variables de cada tema; en alto contraste el borde del asiento propio es de 3 px.
- **Sin cambios** en la API, en Java ni en las pruebas.
- **Verificación:** `mvnw clean verify -Pintegracion`: 33 pruebas unitarias y 40 de integración (PostgreSQL y
  RabbitMQ reales con Testcontainers) en verde, `BUILD SUCCESS`. Revisión visual en modo memoria
  (`.claude/launch.json`, puerto 8090) con un asiento apartado por otro, uno vendido, uno propio y una selección,
  en los temas claro, oscuro y alto contraste; sin errores en la consola. Las 4 pruebas del worker no se
  ejecutaron: la etapa no lo toca.

### Etapa 1: servidor de sockets TCP

- **Decisión aprobada:** los cambios de asiento se avisan entre instancias con **LISTEN/NOTIFY de PostgreSQL**
  (no con RabbitMQ). `pg_notify` va dentro de la misma transacción que el cambio: solo se avisa lo que hizo commit,
  en el orden de los commits, y los avisos siguen aunque RabbitMQ esté caído.
- **Avisos:** `InventarioPostgres` hace `pg_notify('rutabus_asientos', …)` al retener, confirmar, cancelar y vencer
  (el expirador avisa en la misma sentencia, con `RETURNING`). `InventarioEnMemoria` avisa directo dentro del lock
  del asiento. `EscuchaPostgres` (conexión propia con `LISTEN`, reconexión de 1 a 5 s) reparte los avisos de todas
  las instancias a los clientes de la suya.
- **Servidor (`pe.edu.reservas.sockets`):** `ServidorSockets` (SmartLifecycle, hilo aceptador, `Semaphore` de 50
  conexiones, pools fijos de lectores y escritores, PING cada 15 s, `setSoTimeout` de 45 s, apagado con `ADIOS`);
  `ConexionCliente` (cola `ArrayBlockingQueue` de 256 mensajes por cliente, productor-consumidor; si se llena, se
  desconecta solo a ese cliente); `ProtocoloSockets` (cada comando llama a `ServicioReservas`); `Suscripciones` y
  `MensajesSockets`.
- **Protocolo:** los comandos pedidos más los agregados aprobados: `id` opcional que se devuelve, el estado actual
  de los asientos en la respuesta de `SUSCRIBIR`, `RESINCRONIZAR` y `ADIOS`. Además `CONSULTAR {reservaId}`, que el
  cliente de escritorio usará al reconectarse, y el código `INTERNO` para un error inesperado.
- **Despliegue:** Nginx balancea el 5000 con el módulo `stream` (round-robin por conexión; `dos-instancias-tcp.conf`
  y `una-instancia-tcp.conf`), publicado con `HTTP_ESCUCHA` (127.0.0.1 por defecto) y `SOCKET_PUERTO`.
  `EXPOSE 8080 5000` en el Dockerfile. El driver de PostgreSQL pasa a ámbito `compile` (`PGConnection`).
- **Pruebas nuevas:** 14 unitarias (`ServidorSocketsTest`, `ServidorSocketsLimitesTest`, `ConexionClienteTest`) y
  4 de integración (`SocketsDosInstanciasIT`, la prueba distribuida). En las pruebas el socket usa un puerto libre
  (`src/test/resources/config/application.properties`).
- **Verificación:** `mvnw clean verify -Pintegracion`: 47 unitarias (33 + 14) y 44 de integración (40 + 4) en verde.
  Las pruebas de sockets se repitieron 3 veces sin fallas. Con `docker compose up -d --wait`: por el 5000 de Nginx
  las conexiones alternan entre `reservas-1` y `reservas-2`; un cliente suscrito en `reservas-2` recibió los
  `ASIENTO_CAMBIO` de reservas hechas por REST en las dos instancias; `docker compose stop reservas-1` tardó 1.2 s,
  el cliente conectado recibió `ADIOS` y las conexiones nuevas fueron a `reservas-2`; con RabbitMQ detenido se
  confirmó una venta y los avisos `RETENIDO` y `VENDIDO` llegaron igual. Las 4 pruebas del worker no se ejecutaron
  (no cambió).
- **Nota:** con el stack de Docker Compose levantado, la suite de integración compite por la memoria de WSL y una
  prueba existente llegó a su límite de tiempo; con el stack detenido pasa siempre (mismos tiempos que antes del cambio).

### Etapa 2: cliente de escritorio

- **Decisión:** el cliente usa el **socket para todo** (viajes, asientos, operaciones y avisos). Por una sola
  conexión ordenada llegan respuestas y avisos, y la barra puede mostrar qué instancia atiende. REST solo se usa
  en "Probar conexión" (`GET /hola`), para revisar por separado los puertos 8080 y 5000 y detectar un firewall
  que bloquea solo uno. La lógica de reserva no se duplica: el servidor atiende con el mismo `ServicioReservas`.
- **Módulo `cliente-escritorio/`:** Maven propio, versión 0.5.0, Java 17, Swing puro. Su única dependencia es
  Jackson, para el JSON. Fuera de `docker-compose.yml`. `maven-shade-plugin` arma un solo `.jar` de 2.4 MB que
  corre con `java -jar`.
  - `red/`: `ConexionServidor` (una conexión, lector, pedidos con `CompletableFuture` por `id`, `PONG`),
    `ClienteRutaBus` (operaciones, reconexión 1-2-4-5 s, resuscripción, `CONSULTAR` de la reserva propia,
    `RESINCRONIZAR`) y `PruebaConexion`.
  - `modelo/`: `Viaje`, `Reserva`, `MapaAsientos` (idempotente, confinado al hilo de Swing) y `EstadoVisible`.
  - `ui/`: `DialogoConexion`, `VentanaPrincipal`, `PanelAsientos` y `BotonAsiento` (los 5 estados del portal,
    también por forma), `DialogoComprobante`, `Tareas` (hilo "operaciones" con `invokeLater`) y `Textos`.
- **Concurrencia:**
  - El hilo de Swing solo dibuja y es el único que toca el estado de la pantalla.
  - El lector del socket nunca se bloquea.
  - La red se espera en los hilos "operaciones" y "reconexion".
  - **Fotos sin perder avisos:** mientras se espera la respuesta a `SUSCRIBIR` o `ASIENTOS`, los avisos de ese
    viaje se capturan y se aplican sobre la foto. Entregar los avisos y entregar la foto se hace bajo el mismo
    lock, así que cada aviso queda dentro de la foto o llega después de ella.
- **Otros detalles:**
  - Si se cierra el cliente con un asiento apartado, el id se guarda en las preferencias del usuario. Al volver
    a abrir el cliente, la reserva se recupera una sola vez: una segunda ventana abierta en la misma PC no la toma.
  - Cada botón de asiento solo actualiza lo que cambió: repintar los 48 asientos cada segundo tocando el cursor
    y el nombre accesible ocupaba el hilo de Swing.
- **Scripts:**
  - `COMPILAR-CLIENTE.bat`: compila, corre las pruebas y deja el `.jar` en `ejecutable\`.
  - `INICIAR-CLIENTE.bat [IP]`: comprueba que haya Java 17 o superior y busca el `.jar` en `ejecutable\` o
    junto al `.bat`, para llevarlo a otra PC con solo dos archivos.
  - El propio `main()` fija `jdk.net.unixdomain.tmpdir=%PUBLIC%` en Windows, así que `java -jar` también
    funciona cuando la carpeta del usuario tiene espacios.
- **CI:** `cliente-escritorio` entra en la matriz, y el `.jar` con `INICIAR-CLIENTE.bat` se publica como
  artefacto `rutabus-cliente`.
- **Documentación:** `cliente-escritorio/README.md` (requisitos, ejecución en otra PC, uso, hilos, mensajes y
  pruebas). En el README principal: estructura, comandos de prueba (con los conteos actuales 47/44) y enlace.
- **Pruebas:** 18 del cliente, sin pantalla, contra `ServidorFalso` (servidor TCP de prueba).
  - **Conexión:** respuestas por `id` con avisos intercalados y con 8 hilos a la vez; `PONG`; límite de tiempo;
    códigos de error; cierre con pendientes.
  - **Cliente:** reconexión a otra instancia con `SUSCRIBIR` y `CONSULTAR`; aviso antes de la foto; orden de
    los avisos; `RESINCRONIZAR`; servidor apagado; servidor saturado.
  - **Modelo y textos:** el mapa (idempotencia y los 5 estados) y los mensajes. Estables en 5 ejecuciones
    seguidas.
  - `bus-reservas` y el worker no cambiaron.
- **Verificación con Docker:**
  - **Dos `ClienteRutaBus` contra Nginx :5000:** A (en `reservas-2`) vio el asiento apartado por B (en
    `reservas-1`) a los 79 ms. En la carrera por el mismo asiento, A recibió `CONFLICTO` y B `OK`. Al detener
    `reservas-2`, A se reconectó a `reservas-1` en unos 3 s con el mapa al día y siguió recibiendo avisos.
  - **Dos ventanas reales operadas por un programa auxiliar:**
    - B vio "Apartado por otro" a los 55-60 ms del clic de A.
    - B no pudo elegir ese asiento.
    - B compró otro; el comprobante se abrió 1.2 s después y A lo vio "Vendido".
    - Cuando A liberó su asiento, B lo vio libre otra vez.
    - Al detener la instancia de una ventana, la barra mostró "Reconectando…" y en 1 s "Conectado · te atiende"
      la otra instancia.
  - **"Probar conexión":** respuesta correcta en 8080 y 5000, y mensajes claros para un puerto cerrado, un nombre
    inexistente y una IP que no contesta.
  - Las capturas de pantalla se agregarán al README en la etapa 4.

### Etapa 3: acceso desde la red local

- **`scripts/abrir-red-local.ps1`.** Primero revisa y después actúa:
  - **IPv4:** muestra la de la red local. Solo cuenta los adaptadores con puerta de enlace; deja fuera WSL,
    Docker, Hyper-V y las direcciones `169.254.x`.
  - **Perfil de red:** avisa si es Público o de dominio y explica cómo pasarlo a Privado, con la interfaz o con
    `Set-NetConnectionProfile`. No lo cambia por su cuenta.
  - **Escucha:** revisa los puertos 8080 y 5000 con `Get-NetTCPConnection`, mostrando el proceso de cada uno.
    Si escuchan solo en `127.0.0.1`, da el arreglo para Docker o para modo memoria. También vigila que 5432 y
    15672 sigan solo en esta PC.
  - **Reglas del firewall:** crea, si faltan, las de entrada TCP 8080 y 5000 **solo en el perfil Privado**, en
    el grupo "RutaBus":
    - Si una existe pero está mal configurada, la reemplaza.
    - Pregunta `[S/N]`, o no pregunta con `-Confirmar`, y se relanza como administrador con su aviso UAC.
  - **Reglas de bloqueo:** avisa si hay alguna para `java`, `javaw`, `com.docker.backend` o `wslrelay` en el
    perfil Privado. Windows la crea al pulsar "Cancelar" en su aviso, y le gana a cualquier permiso.
  - **Prueba local:** se conecta a la IP de la red desde la misma PC. Eso comprueba la escucha, no el firewall.
  - **Instrucciones para los clientes:** las imprime.
  - **Opciones:** `-SoloRevisar` (solo diagnóstico) y `-Puertos`.
- **`scripts/cerrar-red-local.ps1`:** quita solo las reglas del grupo "RutaBus", con la misma confirmación y
  elevación, y recuerda cómo volver a `127.0.0.1`.
- **Estilo:** los scripts son ASCII con CRLF, sin BOM, como los demás de `scripts/`, para que PowerShell 5.1
  los lea igual en cualquier PC.
- **Documentación:**
  - `DESPLIEGUE.md` §8 reescrita:
    - advertencia sobre el aislamiento del Wi-Fi de la universidad, con el plan B (hotspot del celular o router
      propio);
    - pasos en el servidor para Docker y para modo memoria;
    - tabla para los clientes y cómo cerrar al terminar;
    - tabla "Si no conecta" con 8 casos.
  - `SOCKET_PUERTO` en la tabla de variables. Ajustes en `.env.example`, `bus-reservas/README.md` (prueba en red
    local) y el README principal.
- **Verificación en la PC de desarrollo**, conectada a un Wi-Fi con perfil **Público**:
  - **Diagnóstico con el stack detenido:** avisó del perfil Público, de que nada escuchaba y de que faltaban las
    reglas. Detectó dos reglas de bloqueo reales para `javaw`; como son solo del perfil Público, la versión
    final ya no las marca.
  - **Con `HTTP_ESCUCHA=0.0.0.0`** (solo para la prueba, sin cambiar `.env`):
    - 8080 y 5000 escuchando en la red (`com.docker.backend`), y 5432 y 15672 solo en `127.0.0.1`;
    - el cliente conectó por la IP de la red a los dos puertos.
  - **Modo memoria** con `--server.address=0.0.0.0`: el servidor de sockets escuchó en `0.0.0.0:5000`, y el
    diagnóstico y el cliente funcionaron por la IP de la red.
  - **Reglas con aviso UAC real:** creadas (Allow, Inbound, TCP 8080 y 5000, perfil Private) y quitadas con
    `cerrar-red-local.ps1`. Una segunda ejecución confirmó que no quedó ninguna. El perfil del Wi-Fi no se tocó,
    y Nginx volvió a `127.0.0.1`.
  - Probar desde otra PC o un celular queda para la demostración (etapa 5).
- **Errores corregidos durante la prueba:**
  - en PowerShell 5.1, una función que devuelve un solo elemento entrega el objeto sin `.Count`, y faltaba el
    aviso de 5432 y 15672;
  - al relanzar como administrador con `-File`, la lista de puertos llegaba como texto.
- **Observaciones:**
  - `bus-reservas\ejecutable\bus-reservas-0.4.0.jar` es anterior a la etapa 1. Para usar los sockets en modo
    memoria hay que volver a ejecutar `COMPILAR.bat`; está anotado en la §8.
  - Al recrear Nginx, RabbitMQ también se recreó y el worker quedó `unhealthy` unos 40 s antes de recuperarse
    solo. Los hashes de configuración coinciden, y no tiene relación con esta etapa.

### Etapa 4: documentación, OpenAPI y versión 0.5.0

- **Versión 0.5.0** en:
  - los `pom.xml` de `bus-reservas` y `notificaciones-worker`, y `VERSION` de sus aplicaciones;
  - la prueba que la comprueba y `tools/ClienteLaboratorio.java`;
  - el `.jar` de `COMPILAR.bat`, `INICIAR.bat` e `iniciar.sh`;
  - `docker-compose.yml` (imágenes `rutabus/reservas:0.5.0` y `rutabus/notificaciones-worker:0.5.0`);
  - los títulos de los documentos y los diagramas.

  Los registros históricos (evidencias, VERIFICACION v0.4.0, rendimiento) no se tocaron.
- **OpenAPI y Swagger UI:**
  - **Dependencia:** springdoc `2.10.1`, la línea construida sobre Spring Boot 3.5.16, la misma versión del
    proyecto.
  - **`ConfigOpenApi`:** título, versión, descripción en español, códigos de error y enlace al protocolo de
    sockets.
  - **`@Tag`/`@Operation`/`@ApiResponse`** en los controladores, con secciones en español: Reservas, Viajes,
    Empresas y opiniones, Servidor, Laboratorio de concurrencia.
  - **Rutas:** `/swagger-ui.html` y `/v3/api-docs`, también a través de Nginx. `/actuator` sigue en 404 hacia
    afuera.
  - **Prueba nueva:** `laDescripcionOpenApiYSwaggerUiEstanDisponibles`.
- **`docs/PROTOCOLO-SOCKETS.md`:**
  - formato y los 12 comandos con sus campos;
  - los 4 mensajes que el servidor envía sin que se los pidan, y cómo un aviso pasa de una instancia a otra;
  - los 8 códigos de error y los límites (50 conexiones, 8192 bytes por línea, cola de 256, PING cada 15 s,
    45 s de silencio);
  - una prueba manual con dos terminales.

  Los ejemplos son respuestas reales del servidor 0.5.0.
- **`scripts/probar-sockets.ps1`:** cliente TCP mínimo, en ASCII con CRLF.
  - **Uso:** pedidos sueltos, `-Escuchar <viaje>` para ver los avisos en vivo, `-Interactivo` y `-Servidor`
    para otra PC.
  - **Salida:** colores por tipo de mensaje; contesta solo el PING.
- **Diagramas** (PlantUML, PNG y SVG regenerados con `generar-diagramas.ps1`):
  - **despliegue:** PC servidor con Docker, 2 PCs cliente, la red local y los puertos abiertos.
  - **componentes:** cliente de escritorio, sockets, `Suscripciones` y `EscuchaPostgres`.
  - **nuevo `secuencia-asiento-en-vivo`:** dos clientes compiten por el asiento 7 en instancias distintas;
    `FOR UPDATE`, un `CONFLICTO` y los avisos `NOTIFY` → `ASIENTO_CAMBIO`.
  - **demás títulos:** pasan a v0.5.0.
- **Capturas** (`docs/capturas/cliente-*.jpg`): dos ventanas reales del cliente contra el stack 0.5.0.
  - **Cómo se tomaron:** con un arnés que las opera como un usuario, sin computer use.
  - **Contenido:** las dos ventanas lado a lado, la venta en vivo con el comprobante, el diálogo de conexión y
    la reconexión.
  - **Mejora al capturar:** el cuadro de resultados del diálogo de conexión pasó de 4 a 6 filas, porque la
    línea de la web quedaba oculta.
- **README:**
  - **Sección nueva "Arquitectura cliente-servidor":** diagrama, explicación, capturas y pasos para otra PC.
  - **Otros cambios:**
    - fila nueva en "Qué demuestra";
    - Swagger y sockets en la tabla de direcciones;
    - 48 pruebas;
    - límite nuevo: sin TLS.
- **`docs/SUSTENTACION.md`:** seis preguntas nuevas con números medidos:
  - REST frente a sockets;
  - hilo por conexión en un pool;
  - semáforo de conexiones;
  - cliente lento;
  - aviso de A a B;
  - caída del servidor con clientes conectados.

  Se agregaron también una demostración en vivo y una fila en la tabla de fallos.
- **Documentos del módulo:**
  - `ARQUITECTURA.md`: sección "Cliente-servidor en v0.5.0", diagrama mermaid y tabla de capas;
  - `API.md`: Swagger;
  - `bus-reservas/README.md`: qué agrega la 0.5.0 y el límite de sockets corregido;
  - `VERIFICACION.md`: entrada v0.5.0.
- **Verificación:**
  - **Pruebas, con el stack detenido:**
    - `bus-reservas` `clean verify -Pintegracion`: 48 unitarias y 44 *IT;
    - worker `-Pintegracion`: 4;
    - cliente `clean verify`: 18.

    Todo `BUILD SUCCESS`.
  - **`COMPILAR.bat`:** 48 pruebas y dejó `ejecutable\bus-reservas-0.5.0.jar`. Con ese jar en modo memoria,
    `/hola` dice 0.5.0, Swagger responde 200 y `HOLA` por sockets funciona.
  - **`docker compose build` y `up -d --wait`:**
    - todo `healthy`;
    - `/hola` alterna `reservas-1`/`reservas-2` con 0.5.0;
    - Swagger UI revisado en el navegador.
  - **Aviso entre instancias:** `probar-sockets.ps1 -Escuchar` en una instancia recibió el `ASIENTO_CAMBIO`
    de un `RETENER` hecho en la otra.
  - **Arnés de ventanas:** B vio el asiento de A 85–119 ms después del clic. La reconexión tardó ~1 s.

### Etapa 5: guion de la demostración, adaptado a un video

- **Cambio pedido al aprobar el plan:** no hay exposición en vivo. La entrega es un video grabado (YouTube), con los
  tres integrantes en cámara, más el informe.
- **`docs/DEMO-RED.md`:**
  - 10 escenas (6 min 25 s) con duración, quién habla, acciones y qué se debe ver;
  - cómo grabar las dos PCs a la vez (OBS en cada una y un celular con ambas pantallas), sincronizar y unir;
  - asientos para cada toma, qué mostrar en primer plano y qué repetir;
  - casillas de preparación y cierre, plan B, problemas frecuentes y registro del ensayo.
- **`docs/SUSTENTACION.md`:** el guion anterior del video (6 min 30 s, sin la parte en red y con el dato viejo de 77
  pruebas) se reemplazó por un enlace, para no tener dos guiones. Quedan las demostraciones de respaldo, las
  de fallos y las preguntas.
- **Enlaces** en `README.md` y `docs/DESPLIEGUE.md`.
- **Corrección de la etapa 4:** en `PROTOCOLO-SOCKETS.md`, el motivo del `ADIOS` no era el texto real del servidor.
- **Sin cambios de código.** `COMPILAR-CLIENTE.bat` se ejecutó para actualizar `ejecutable\`: 18 pruebas en verde.
  No se repitieron las suites del servidor ni del worker.
- **Ensayo en esta PC** con dos ventanas reales del cliente, en un proyecto de Docker aparte (`rutabus-ensayo`), ya
  eliminado. No se tocaron los datos, el `.env` ni el firewall:
  - aviso en vivo en 318 ms (85–119 ms en la etapa 4);
  - dos clics en el mismo instante: uno ganó y el otro recibió el mensaje de conflicto;
  - `PRUEBA_CONCURRENCIA`: 1 ganador y 99 conflictos en dos corridas, 50 y 50 por instancia;
  - instancia detenida: `ADIOS` en la terminal, "Reconectando…" durante 1,1 s y la reserva confirmada después;
  - RabbitMQ apagado: venta confirmada con 1 evento pendiente; la notificación salió 57 s después de encenderlo.
- **Pendiente del equipo:** ensayar con las PCs y la red reales. No se probó la conexión desde otra PC ni un celular.
