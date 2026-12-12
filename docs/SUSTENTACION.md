# Sustentación de RutaBus 0.5.0

La entrega es un **video grabado** (YouTube), en el que los tres integrantes explican en cámara, más el
**informe**. No hay exposición en vivo.

Este documento reúne las demostraciones de respaldo, las de fallos y las preguntas probables. Sirve para
preparar lo que dirá cada uno en el video y para el informe.

## 1. Guion del video

Está en [DEMO-RED.md](DEMO-RED.md): escenas con su duración, quién habla y qué se ve, cómo grabar las dos PCs a
la vez, qué tomas repetir, plan B y problemas frecuentes.

## 2. Demostraciones de respaldo

Las más rápidas y seguras, por si hace falta una toma suelta o una prueba para el informe:

1. `docker compose ps` (todo `healthy`) y `/hola` alternando.
2. `PRUEBA_CONCURRENCIA.bat` (unos 3 s).
3. `docker compose stop reservas-1` y recargar el portal: sigue funcionando. `docker compose start reservas-1`.
4. `docker compose stop rabbitmq`, confirmar una compra en el portal, mostrar el evento pendiente,
   `docker compose start rabbitmq` y ver la notificación en el log del worker.
5. Dos clientes de escritorio (`INICIAR-CLIENTE.bat`, idealmente en otras PCs) en el mismo viaje: uno aparta
   un asiento y el otro lo ve cambiar al instante. Luego `docker compose stop` de la instancia que atiende a
   uno de ellos: pasa a "Reconectando…" y vuelve conectado a la otra. Sin otras PCs basta con
   `.\scripts\probar-sockets.ps1 -Escuchar LIM-ICA-01` en una terminal y una compra en el portal.

**Si alguna no sale,** usa la evidencia guardada en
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
