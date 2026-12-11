# Sustentación de RutaBus 0.5.0

Este documento sirve para dos cosas: grabar el **video de demostración** (entre 5 y 7 minutos)
y preparar la **exposición**. También tiene las demostraciones de fallos y las preguntas probables.

## 1. Guion del video (6 min 30 s)

Duración objetivo: **6:30**, con 30 s de margen hacia cada lado. Las pruebas largas
(failover, RabbitMQ caído) se graban aparte y se recortan a lo esencial: el video muestra el
comando, el momento de la caída y el resultado final, sin las esperas.

| Tiempo | Duración | Criterio de la rúbrica | En pantalla | Qué decir (idea, no lectura literal) |
|---|---|---|---|---|
| 0:00 – 0:25 | 25 s | — | README del repositorio (título, diagrama) | "RutaBus vende pasajes de bus. El reto: muchos compradores compiten por el mismo asiento desde dos servidores, y nunca se puede vender dos veces. Además, cada venta debe generar una notificación aunque algún componente falle." |
| 0:25 – 1:10 | 45 s | Arquitectura con UML (15 %) | `docs/diagramas/componentes.png`, luego `despliegue.png` | Nginx reparte entre dos instancias de reservas; PostgreSQL es la única fuente de verdad; RabbitMQ lleva los eventos a un worker independiente con su propia base. Despliegue: 6 contenedores con límites de memoria y CPU. |
| 1:10 – 1:40 | 30 s | Concurrencia (25 %) | Laboratorio: tarjeta "Doble reserva" y luego "Deadlock" | Dentro de una JVM: la variante sin lock vende dos veces; con `ReentrantLock`, una. Deadlock real detectado con `ThreadMXBean` y corregido con orden común de locks. |
| 1:40 – 2:20 | 40 s | Concurrencia (25 %) | `InventarioPostgres.retener` (FOR UPDATE) y el índice único en `V1__inventario.sql` | Entre JVM distintas, el lock lo guarda la base: `SELECT … FOR UPDATE` sobre la fila del asiento. El índice único parcial es la segunda defensa (experimento: sin el lock, el índice rechazó 73 inserciones y no hubo duplicados). |
| 2:20 – 2:50 | 30 s | Concurrencia + Distribución | Terminal: `PRUEBA_CONCURRENCIA.bat` | 100 solicitudes al mismo asiento por Nginx: **1 respuesta 201, 99 respuestas 409**, atendidas 50 por `reservas-1` y 50 por `reservas-2`. |
| 2:50 – 3:30 | 40 s | Comunicación y distribución (20 %) | `/hola` repetido; luego `prueba-failover.ps1 -Modo kill` (recortado) | Se mata `reservas-1` en plena carga: el servicio sigue con `reservas-2`; solo fallan las solicitudes que estaban en curso (13 de 10,892, en unos 150 ms) y **no hay asientos duplicados**. Con `docker stop`, 0 fallas. |
| 3:30 – 4:10 | 40 s | Comunicación y distribución (20 %) | `prueba-rabbit-caido.ps1` (recortado) y el diagrama de secuencia | Patrón outbox: la venta y su evento en la misma transacción. Con RabbitMQ apagado se vendieron 20 pasajes; los eventos esperaron y salieron solos al volver. |
| 4:10 – 4:35 | 25 s | Comunicación y distribución (20 %) | `docker compose logs notificaciones-worker` y la consulta `entregas=2, notificaciones=1` | Entrega "al menos una vez": un evento puede llegar repetido. El worker registra cada `evento_id` con clave primaria y notifica una sola vez. Un mensaje inválido va a la cola de errores. |
| 4:35 – 5:25 | 50 s | Estrés y rendimiento (15 %) | `fig3-throughput.png`, `fig5-confirmaciones.png` y la tabla de CPU | 1, 10, 50 y 100 usuarios, 3 repeticiones, 1 contra 2 instancias. Con pagos, dos instancias confirman el doble (7.2 → 14.8 por segundo). Sin contención, solo 1.2×, porque el cuello de botella pasa a PostgreSQL (hasta 97 % de su CPU). Cero errores y cero duplicados en 42 corridas. |
| 5:25 – 6:05 | 40 s | Repositorio + manual (15 %) | GitHub: README → `docs/DESPLIEGUE.md`; terminal: `docker compose up -d --wait` (todo `healthy`) | Cualquiera clona el repositorio, copia `.env` y levanta todo con un comando. El manual cubre requisitos, verificación y solución de problemas. 77 pruebas automáticas con PostgreSQL y RabbitMQ reales. |
| 6:05 – 6:30 | 25 s | Informe (10 %) y cierre | README: "Límites conocidos" | Límites honestos: una sola copia de PostgreSQL y RabbitMQ, sin autenticación, pagos simulados. Siguiente paso: réplica de la base. El detalle está en el informe. |

### Antes de grabar

1. Plan de energía **Equilibrado** o **Alto rendimiento**, PC conectada a la corriente,
   notificaciones de Windows desactivadas (Asistente de concentración).
2. Sistema limpio: `docker compose down -v`, `docker compose up -d --wait`.
3. Terminal con fuente de 16 pt o más; navegador al 125 % de zoom.
4. Pestañas abiertas en orden: README en GitHub, diagramas, laboratorio, código en el IDE,
   figuras de rendimiento.
5. Graba aparte, una vez cada uno, `prueba-failover.ps1 -Modo kill` y `prueba-rabbit-caido.ps1`;
   en la edición deja solo el comando, la caída y el `RESULTADO`.
6. Resolución 1920×1080; audio con micrófono cercano; sin música de fondo.

## 2. Guía para la exposición en vivo

Si la exposición no admite video, sigue el mismo orden del guion, con estas demostraciones en vivo
(las más rápidas y seguras):

1. `docker compose ps` (todo `healthy`) y `/hola` alternando.
2. `PRUEBA_CONCURRENCIA.bat` (unos 3 s).
3. `docker compose stop reservas-1` y recargar el portal: sigue funcionando. `docker compose start reservas-1`.
4. `docker compose stop rabbitmq`, confirmar una compra en el portal, mostrar el evento pendiente,
   `docker compose start rabbitmq` y ver la notificación en el log del worker.
5. Dos clientes de escritorio (`INICIAR-CLIENTE.bat`, idealmente en otras PCs) en el mismo viaje: uno aparta
   un asiento y el otro lo ve cambiar al instante. Luego `docker compose stop` de la instancia que atiende a
   uno de ellos: pasa a "Reconectando…" y vuelve conectado a la otra. Sin otras PCs basta con
   `.\scripts\probar-sockets.ps1 -Escuchar LIM-ICA-01` en una terminal y una compra en el portal.

**Plan B:** si algo falla en vivo, muestra la evidencia guardada en
`bus-reservas/evidencias/` (failover, concurrencia, laboratorio) y `rendimiento/resultados/`.

## 3. Demostraciones de fallos (referencia rápida)

| Falla | Comando | Resultado esperado |
|---|---|---|
| Una instancia cae ordenadamente | `.\scripts\prueba-failover.ps1` | 0 fallas, 0 duplicados |
| Una instancia muere de golpe | `.\scripts\prueba-failover.ps1 -Modo kill` | Pocas fallas (solo las solicitudes en curso), 0 duplicados |
| RabbitMQ caído | `.\scripts\prueba-rabbit-caido.ps1` | Ventas 201/200, eventos pendientes, salen solos al volver |
| Worker caído | `docker compose stop notificaciones-worker`, vender, `docker compose start notificaciones-worker` | Los mensajes esperan en la cola y se procesan al volver |
| Evento repetido | En la base `rutabus`: `UPDATE evento_outbox SET publicado_en = NULL WHERE id = '<id>'` | En `notificaciones`: `entregas = 2`, una sola notificación |
| Base de datos caída | `docker compose stop postgres` | La API responde 503 `BD_NO_DISPONIBLE` (no 500); se recupera sola al volver |
| Cae la instancia de un cliente de escritorio | `docker compose stop reservas-1` (o `reservas-2`) | El cliente recibe `ADIOS`, muestra "Reconectando…" y en 1 a 3 s vuelve por la otra instancia con el mapa al día |

## 4. Preguntas probables

**¿Por qué no basta el `ReentrantLock` de la v0.3.0?**
Porque protege solo dentro de una JVM. Con dos instancias, cada una tendría su propio lock y
su propio inventario, y el mismo asiento se vendería dos veces. Por eso el lock pasó a la base:
`SELECT … FOR UPDATE` lo respetan todas las instancias.

**¿Por qué `SELECT … FOR UPDATE` y no un `UPDATE` condicional?**
Las dos opciones son atómicas. `FOR UPDATE` conserva la misma lógica de la versión en memoria
(bloquear, vencer si corresponde, comprobar y asignar) y deja visible la sección crítica.
El índice único parcial cubre cualquier error que quedara en Java.

**¿Cómo evitan los deadlocks?**
Con un orden común de locks: primero el asiento y después la reserva, en todas las operaciones.
El expirador usa `SKIP LOCKED`, así que nunca espera a otra transacción. Hay una prueba con dos
expiradores y compradores a la vez.

**¿Qué pasa si la instancia cae justo después de vender y antes de publicar el evento?**
Nada se pierde: el evento ya está guardado en el outbox en la misma transacción que la venta.
El publicador de cualquier instancia lo envía después.

**¿Y si cae después de publicar pero antes de marcarlo como publicado?**
El evento se envía otra vez ("al menos una vez"). El worker lo reconoce por su `evento_id` y no
notifica de nuevo: efecto único. Se probó forzando el reenvío (`entregas=2`, una notificación).

**¿Por qué no "exactamente una vez"?**
En una red, la entrega exactamente una vez no se puede garantizar entre dos sistemas
independientes. Lo que sí se garantiza es el efecto único, con un consumidor idempotente.

**¿Por qué el semáforo sigue siendo local?**
Limita la capacidad de pagos de cada instancia (3), no la exclusividad del asiento. Con dos
instancias el límite total es 6. Eso es justamente lo que mide el escenario B de rendimiento.

**¿Por qué dos instancias no duplican el rendimiento del escenario A?**
Porque comparten la misma PostgreSQL, que con 1 CPU llega al 97 %. El cuello de botella se
traslada a la base. Para escalar más habría que escalar la base (réplicas de lectura, más CPU).

**¿Qué pasa si cae Nginx o PostgreSQL?**
Son una sola copia: el sistema no lo tolera. Está declarado como límite. La solución sería
duplicarlos (Nginx activo-pasivo, PostgreSQL con réplica y conmutación por error).

**¿Cómo se sabe que las pruebas prueban algo?**
Se quitó a propósito cada mecanismo y se comprobó que la prueba lo detecta: sin el candado de
la carga inicial, la prueba de dos instancias falló 3 de 3 veces; sin `FOR UPDATE`, el índice
tuvo que rechazar 73 inserciones.

**¿Por qué el 502 cuando se mata una instancia?**
Una solicitud POST que ya llegó a la instancia no se puede reenviar automáticamente porque no es
idempotente. Nginx solo reintenta cuando la conexión falla antes de enviarla. El cliente debe
consultar antes de reintentar; la retención incierta vence sola a los 120 s.

### Cliente-servidor y sockets (v0.5.0)

**¿Por qué sockets TCP si ya hay una API REST?**
REST es pedido-respuesta: el servidor solo habla cuando el cliente pregunta. Para ver al instante que
otro cliente apartó un asiento, con REST habría que consultar cada segundo, con miles de pedidos
inútiles y aun así con retraso. Con una conexión TCP abierta, el servidor **empuja** el aviso
`ASIENTO_CAMBIO` apenas ocurre (medido: 55–120 ms en la misma PC). Los dos conviven: REST para el
portal, la integración y Swagger; sockets para el cliente de escritorio. Las dos vías llaman al
mismo `ServicioReservas`, así que la exclusividad del asiento no depende de la vía.

**¿Por qué un hilo por conexión, y por qué dentro de un pool?**
- **Un hilo por conexión** permite leer con llamadas bloqueantes, una línea tras otra. El código de
  cada cliente queda tan simple como un bucle, sin selectores ni máquinas de estado.
- **El pool tiene tamaño fijo** porque crear un hilo por cada conexión sin límite agotaría la
  memoria si llegaran muchos clientes.
- **Cada cliente usa dos hilos:** un lector, que atiende los comandos, y un escritor, que vacía su
  cola de salida.
- **Ninguna tarea queda esperando turno:** los dos pools tienen exactamente el tamaño del cupo de
  conexiones (50).

Con miles de clientes convendría NIO o los hilos virtuales de Java 21; para una red local, 50 por
instancia sobra.

**¿Para qué sirve el semáforo de conexiones?**
Pone un techo a los clientes simultáneos por instancia: 50 permisos.
- **Hay cupo:** el hilo aceptador hace `tryAcquire()` sin esperar y la conexión se atiende.
- **No hay cupo:** responde `ERROR SATURADO` y cierra al instante. El cliente sabe qué pasó y no
  se queda colgado.
- **El permiso se devuelve** al cerrarse la conexión, por cualquier motivo.

Es el mismo patrón del semáforo de pagos, aplicado a la admisión. Lo prueba
`elSemaforoLimitaLasConexionesYDevuelveElCupoAlCerrar`.

**¿Qué pasa con un cliente lento, que no lee lo que se le envía?**
Cada conexión tiene una cola de salida con capacidad para 256 mensajes. Funciona como
productor-consumidor:
- **Producen** el lector (las respuestas) y la escucha de PostgreSQL (los avisos).
- **Consume** el hilo escritor de esa conexión.

Si el cliente no lee, el buffer TCP se llena, el escritor se bloquea y la cola crece. Al llenarse,
el servidor **desconecta a ese cliente**. Nunca bloquea al que reparte los avisos, así que los
demás clientes no se enteran de su lentitud y la memoria no crece sin límite. Lo prueba
`unClienteLentoSeDesconectaSinFrenarALosDemas`.

Un cliente que desaparece sin cerrar (cable desconectado) se detecta con el `PING` cada 15 s y el
límite de 45 s de silencio.

**Si un cliente está en la instancia A y el cambio ocurre en B, ¿cómo se entera?**
Por PostgreSQL, con `LISTEN/NOTIFY`, sin memoria compartida entre JVM:
1. La transacción que cambia el asiento en B ejecuta `pg_notify('rutabus_asientos', …)`.
2. PostgreSQL entrega la notificación a todas las conexiones que hicieron `LISTEN`, y **solo si la
   transacción se confirma**. Un rollback no avisa nada falso.
3. `EscuchaPostgres` de A la recibe y se la pasa a `Suscripciones`.
4. `Suscripciones` encola el aviso a cada cliente suscrito a ese viaje.

Si la escucha pierde la conexión con la base, se reconecta y envía `RESINCRONIZAR` para que los
clientes relean el mapa: un aviso perdido no deja un mapa desactualizado. Lo prueban
`loQueSeHacePorRestEnBLlegaAlClienteSuscritoEnA` y `siSeCortaLaEscuchaSeReconectaYPideResincronizar`.

**¿Qué pasa si el servidor cae con clientes conectados?**
- **Apagado ordenado** (`docker compose stop`): la instancia despide a cada cliente con `ADIOS`. El
  cliente muestra "Reconectando…", reintenta tras 1, 2, 4 y luego cada 5 s, y Nginx lo lleva a la otra
  instancia. Al volver, el cliente se suscribe de nuevo al viaje que miraba y consulta su reserva.
  Medido: de 1 a 3 s.
- **Muerte brusca:** el sistema operativo cierra el socket y el cliente lo detecta al instante. Si
  la red se corta en silencio, lo detecta a lo más en 45 s.
- **La reserva no se pierde,** porque vive en PostgreSQL y no en la memoria de la instancia.
- **Si cae a mitad de un `CONFIRMAR`,** el cliente no reintenta a ciegas: al reconectarse pregunta
  con `CONSULTAR` cómo quedó.
- **Si cae la PC servidor entera,** los clientes siguen en "Reconectando…" hasta que vuelva. Una
  retención no confirmada vence sola a los 120 s.
