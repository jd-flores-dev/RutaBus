# Arquitectura v0.5.0 (módulo bus-reservas)

Los diagramas UML del sistema completo están en `../../docs/diagramas/`:
componentes, despliegue, secuencia de reserva y evento, clases del dominio y estados.

## Componentes

~~~mermaid
flowchart TD
    W["Navegador: portal y laboratorio"] -->|"HTTP / JSON"| N["Nginx (Compose)"]
    C["Clientes Java independientes"] -->|"HTTP / JSON"| N
    D["Cliente de escritorio (otra PC)"] -->|"TCP :5000, línea JSON"| N
    N --> S["ServidorSockets (2 instancias)"]
    S --> R
    S --> SU["Suscripciones"]
    N --> A["Controladores web (2 instancias)"]
    A --> R["ServicioReservas"]
    A --> O["ServicioOpiniones"]
    A --> L["ServicioLaboratorio"]
    R -->|"InventarioReservas"| I["InventarioEnMemoria | InventarioPostgres"]
    O -->|"AlmacenOpiniones"| P["OpinionesEnMemoria | OpinionesPostgres"]
    E["Expirador programado"] --> I
    I -->|"modo postgres"| DB[("PostgreSQL")]
    PO["PublicadorOutbox"] --> DB
    PO -->|"AMQP"| MQ["RabbitMQ"]
    L --> X["Experimentos con recursos propios"]
    DB -->|"NOTIFY rutabus_asientos"| EP["EscuchaPostgres"]
    EP --> SU
    SU -->|"ASIENTO_CAMBIO"| S
~~~

El mismo código corre en dos modos. En **memoria** es un monolito por capas en una JVM,
como en v0.3.0. En **postgres** (perfil de Spring) dos o más instancias comparten el
inventario, las opiniones y el outbox en PostgreSQL. Los puertos `InventarioReservas` y
`AlmacenOpiniones` permiten cambiar de modo sin tocar el dominio ni los servicios.

## Capas y archivos

| Capa | Archivos | Función |
|---|---|---|
| Arranque | ReservasApplication | Inicia Spring y el planificador |
| Dominio | Modelo, InventarioReservas, ErrorReserva | Datos, estados y contrato atómico |
| Puertos de aplicación | AlmacenOpiniones | Contrato del almacén de opiniones |
| Aplicación | ServicioReservas, ServicioOpiniones | Casos de uso, capacidad de atención, opiniones |
| Infraestructura (memoria) | InventarioEnMemoria, OpinionesEnMemoria, CatalogoViajes, Configuracion | RAM, locks, datos de muestra, beans y vencimiento |
| Infraestructura (postgres) | InventarioPostgres, OpinionesPostgres, InicializadorCatalogo, ConfigPostgres | Transacciones, FOR UPDATE, carga única del catálogo |
| Mensajería | PublicadorOutbox, ConfigRabbit | Outbox → RabbitMQ con confirmación del broker |
| Avisos entre instancias | EscuchaPostgres | `LISTEN rutabus_asientos`; reconexión y `RESINCRONIZAR` si se corta |
| Sockets | ServidorSockets, ConexionCliente, ProtocoloSockets, MensajesSockets, Suscripciones, ConfigSockets | Puerto 5000: semáforo de cupos, lector y escritor por conexión, avisos en vivo |
| Esquema | db/migration/V1-V3 (Flyway) | Inventario, opiniones y outbox |
| Web | ApiController, ApiErrores, RegistroActividad, LaboratorioController, ConfigOpenApi | HTTP, validación de formato, estados y registro |
| Laboratorio | ServicioLaboratorio y Laboratorio* | Orquestación y seis escenarios aislados |
| Interfaz | static/index.html, app.js, styles.css | Experiencia del viajero |
| Interfaz académica | static/laboratorio.html, laboratorio.js, laboratorio.css | Ejecutar, visualizar y exportar demostraciones |
| Clientes | tools/ClienteConcurrente.java, ClienteLaboratorio.java | Procesos HTTP separados |

## Reglas del inventario

Las mismas reglas en los dos modos. En memoria:

- Exclusividad por viaje y número de asiento.
- ReentrantLock por asiento, compartido por sus compradores.
- ConcurrentHashMap para almacenamiento, más lock para la operación compuesta.
- Respuestas con records y listas copiadas; no se expone el estado mutable interno.
- Retención por 120 segundos por defecto; el lock se libera al terminar la operación.
- Vencimiento comprobado al operar y con un planificador de delay 1000 ms.
- Confirmación idempotente en el estado de reserva; no existe proveedor de cobro.
- Solo una retención vigente puede cancelarse; no hay reembolso de vendidos.
- Una reserva antigua no puede confirmar ni liberar una retención posterior.
- Las lecturas de un bus son consistentes por asiento, no una instantánea global.
- El navegador actualiza por polling; el servidor revalida al reservar.
- El semáforo de atenciones tiene tres permisos por defecto y espera hasta 5 s.
- No se mantiene el lock del asiento durante la espera artificial del pago.
- Un lock o semáforo de esta JVM no coordina varias instancias servidor.

En PostgreSQL (InventarioPostgres):

- El lock por asiento es `SELECT … FOR UPDATE` sobre la fila de `asiento`; lo respetan todas las instancias.
- Segunda defensa: índice único parcial, a lo sumo una reserva RETENIDA o CONFIRMADA por asiento.
- Orden común de locks: primero el asiento, luego la reserva.
- Transacciones cortas con TransactionTemplate; ninguna conexión abierta durante el pago simulado.
- Reloj único: `clock_timestamp()` de la base, en microsegundos.
- Un rechazo (409) se lanza después del commit para no deshacer un vencimiento.
- El expirador vence por lotes con `FOR UPDATE SKIP LOCKED`: dos instancias no se bloquean entre sí.
- El catálogo se carga una sola vez bajo `pg_advisory_xact_lock` y se guarda la fecha base.
- El semáforo de pagos sigue siendo local: 3 permisos por instancia (capacidad, no exclusividad).

## Diseño del laboratorio

ServicioLaboratorio no recibe el inventario de los viajeros ni ServicioReservas.
Cada caso crea sus propios locks, semáforos, colas o inventario.
Un semáforo de ejecución evita experimentos simultáneos en una misma instancia.

Trabajadores administra pools con nombre y cierre determinista:
shutdownNow, interrupción de esperas y awaitTermination acotado.
Los hilos son daemon como respaldo, pero el cierre también exige su terminación.

El deadlock es real y se detecta con ThreadMXBean. Usa locks interruptibles para
recuperarlo. Después se prueban orden común y tryLock(timeout).
El ejemplo vulnerable fuerza el intercalado mediante una barrera; su código
deliberadamente incorrecto solo pertenece a ese experimento.

Los tiempos son de ejecución y espera simulada. El escenario de pool compara
las mismas tareas y comprueba sus resultados. No se afirma mejora de CPU,
escalado lineal ni un rendimiento específico del inventario real.

La bitácora usa contador y cola concurrentes. Las respuestas contienen eventos
ordenados por su secuencia, métricas y referencias de código.
No hay progreso por WebSocket: una respuesta HTTP trae el experimento terminado.
Los registros de las demostraciones y los contadores del inventario son separados.

## Catálogo y opiniones

504 salidas de muestra, ocho destinos, tres empresas, tres servicios y siete fechas.
El recorrido SVG es esquemático y no utiliza coordenadas geográficas.
ServicioOpiniones protege por empresa la edición y el cálculo coherente.
Un UUID de navegador identifica una opinión editable; no autentica a la persona.
Los comentarios se insertan mediante textContent.

## Distribución en v0.4.0

- **REST** detrás de Nginx (round-robin). Las rutas del laboratorio se fijan a `reservas-1`
  porque sus métricas son de una JVM.
- **Outbox**: confirmar guarda la venta y el evento `ReservaConfirmada` en la misma transacción.
  `PublicadorOutbox` (en cada instancia, cada 1 s) toma pendientes con `SKIP LOCKED`, publica
  con confirmación del broker y mensajes obligatorios, y solo entonces marca `publicado_en`.
  Con RabbitMQ caído se sigue vendiendo; los eventos esperan.
- **notificaciones-worker** (proyecto aparte, base propia): registra cada `evento_id` con
  clave primaria y notifica solo la primera vez. Garantía: entrega "al menos una vez" con
  efecto único. Mensajes inválidos van a una DLQ sin reintentos.
- **Tolerancia a fallos** medida: caída de una instancia (`docker stop` o `kill`), de
  RabbitMQ y del worker, sin duplicados ni eventos perdidos.

Una sola copia de PostgreSQL, RabbitMQ y Nginx: el sistema no tolera la caída de la base.
REST, AMQP, sockets TCP y `LISTEN/NOTIFY` son las comunicaciones implementadas; gRPC, Saga,
Event Sourcing, modelo actor y discovery quedan fuera del alcance.

## Cliente-servidor en v0.5.0

- **Servidor de sockets** (`ServidorSockets`, puerto 5000). Un hilo aceptador entrega cada conexión, si hay
  cupo en un `Semaphore` (50), a un hilo lector y a un hilo escritor, cada uno de un pool fijo. Sin cupo,
  responde `ERROR SATURADO` y cierra.
- **Cola de salida por conexión** (256 mensajes): el escritor la consume. Un cliente lento la llena y se le
  desconecta sin frenar a los demás.
- **Conexiones muertas:** se detectan con `PING` cada 15 s y un límite de 45 s sin recibir nada.
- **Protocolo** (`ProtocoloSockets`): una línea JSON por mensaje. Cada comando llama a `ServicioReservas`,
  igual que `ApiController`, y los errores usan los mismos códigos que la API. Detalle en
  [docs/PROTOCOLO-SOCKETS.md](../../docs/PROTOCOLO-SOCKETS.md).
- **Avisos en vivo.** Cada cambio de asiento produce un `CambioAsiento`:
  - **modo memoria:** lo emite `InventarioEnMemoria` dentro del lock del asiento;
  - **modo postgres:** `InventarioPostgres` ejecuta `pg_notify` dentro de la transacción y PostgreSQL lo
    entrega a todas las instancias solo al confirmarse; `EscuchaPostgres` lo recibe.

  En los dos modos, `Suscripciones` (mapa concurrente viaje → conexiones) lo encola a cada suscrito.
- **Apagado ordenado:** `SmartLifecycle` deja de aceptar conexiones y despide a cada cliente con `ADIOS`. El
  cliente de escritorio se reconecta y Nginx (módulo `stream`) lo lleva a la otra instancia.
- **OpenAPI:** springdoc describe la API REST en `/v3/api-docs` y la muestra en `/swagger-ui.html`.

Ver los diagramas [componentes](../../docs/diagramas/componentes.png), [despliegue](../../docs/diagramas/despliegue.png)
y [asiento en vivo](../../docs/diagramas/secuencia-asiento-en-vivo.png).
