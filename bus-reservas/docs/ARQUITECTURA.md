# Arquitectura v0.3.0

## Componentes

~~~mermaid
flowchart TD
    W["Navegador: portal y laboratorio"] -->|"HTTP / JSON"| A["Controladores web"]
    C["Clientes Java independientes"] -->|"HTTP / JSON"| A
    A --> R["ServicioReservas"]
    A --> O["ServicioOpiniones"]
    A --> L["ServicioLaboratorio"]
    R -->|"InventarioReservas"| I["InventarioEnMemoria"]
    E["Expirador programado"] --> I
    L --> X["Experimentos con recursos propios"]
~~~

Un backend Spring Boot y Tomcat integrado sirve recursos estáticos y API.
Es un monolito por capas, ejecutado en un solo proceso JVM.
Los clientes pueden ejecutarse en el mismo equipo o conectarse por LAN.
La red local requiere habilitar la dirección de escucha del servidor.

## Capas y archivos

| Capa | Archivos | Función |
|---|---|---|
| Arranque | ReservasApplication | Inicia Spring y el planificador |
| Dominio | Modelo, InventarioReservas, ErrorReserva | Datos, estados y contrato atómico |
| Aplicación | ServicioReservas, ServicioOpiniones | Casos de uso, capacidad de atención, opiniones |
| Infraestructura | InventarioEnMemoria, CatalogoViajes, Configuracion | RAM, locks, datos de muestra, beans y vencimiento |
| Web | ApiController, ApiErrores, RegistroActividad, LaboratorioController | HTTP, validación de formato, estados y registro |
| Laboratorio | ServicioLaboratorio y Laboratorio* | Orquestación y seis escenarios aislados |
| Interfaz | static/index.html, app.js, styles.css | Experiencia del viajero |
| Interfaz académica | static/laboratorio.html, laboratorio.js, laboratorio.css | Ejecutar, visualizar y exportar demostraciones |
| Clientes | tools/ClienteConcurrente.java, ClienteLaboratorio.java | Procesos HTTP separados |

## Reglas del inventario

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

## Evolución prevista para el final

Una implementación PostgreSQL del contrato deberá conservar la atomicidad con
transacciones cortas y bloqueo de fila o una actualización condicional equivalente.
Se verificará desde procesos servidor separados.

La confirmación y el evento pendiente se guardarían en una transacción outbox.
Un publicador enviaría a RabbitMQ; un trabajador independiente deduplicaría los
eventos y registraría la notificación. Esto todavía no está implementado.

REST es la opción actual de comunicación. gRPC, sockets manuales, Saga,
Event Sourcing, modelo actor, livelock, discovery y resiliencia requieren
implementación y decisiones adicionales según la evaluación.
