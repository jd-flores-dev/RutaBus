# Esquema del informe final

Sigue la estructura del informe parcial. Cada sección indica qué escribir, qué figuras o tablas
usar y de dónde salen los datos. Todas las cifras son de la **versión final**: la verificación
desde cero (`bus-reservas/docs/VERIFICACION.md`) y la corrida oficial de rendimiento
`rendimiento/resultados/20261127-143523/`.

## Ficha

- Título: *RutaBus: sistema distribuido de reservas de pasajes con control de concurrencia*.
- Curso, docente, periodo, integrantes y fecha.
- Versión del software: 0.4.0. Repositorio: `<enlace de GitHub>`. Video: `<enlace>`.

## Resumen

Unas 200-250 palabras y 4-6 palabras clave (*concurrencia, sistemas distribuidos,
PostgreSQL, RabbitMQ, patrón outbox, idempotencia*). Debe incluir:

- **Problema:** exclusividad de un asiento cuando varios servidores atienden a la vez.
- **Solución:** bloqueo de fila en PostgreSQL, balanceo con Nginx, outbox → RabbitMQ y consumidor idempotente.
- **Resultados:** 1/99 con dos instancias; 0 duplicados en todas las pruebas; 2.06× en confirmaciones
  con dos instancias (7.2 → 14.8 por segundo) y 1.15-1.19× sin contención (cuello de botella en la base).

## 1. Planteamiento del problema

- **Contexto:** la v0.3.0 era un solo proceso con el inventario en RAM.
- **Problema:** con dos instancias, cada `ReentrantLock` protege solo su propia JVM, así que
  el mismo asiento se vendería dos veces.
- **Objetivo general:** llevar RutaBus a un sistema distribuido que conserve la exclusividad
  por asiento y tolere fallas parciales.
- **Objetivos específicos** (uno por criterio de la rúbrica): inventario compartido y consistente,
  balanceo, mensajería asíncrona confiable, tolerancia a fallos, medición de rendimiento,
  despliegue reproducible.
- **Alcance y limitaciones:** una sola copia de PostgreSQL, RabbitMQ y Nginx; sin autenticación;
  pagos y notificaciones simulados; mediciones en una sola PC.

## 2. Antecedentes (marco teórico)

- **Concurrencia en una JVM:** condición de carrera, sección crítica, `ReentrantLock`,
  `Semaphore`, `CyclicBarrier`, productor-consumidor, deadlock y sus cuatro condiciones.
  Remite al laboratorio de la v0.3.0.
- **Control de concurrencia en bases de datos:** bloqueo pesimista (`SELECT … FOR UPDATE`),
  `SKIP LOCKED`, niveles de aislamiento (READ COMMITTED) y restricciones únicas parciales.
- **Sistemas distribuidos:** balanceo de carga, fallas parciales, consistencia.
- **Mensajería:** semánticas de entrega (como máximo una vez, al menos una vez), confirmaciones
  del publicador, *dead-letter queue*, patrón **outbox** y **consumidor idempotente**.
- **Antecedente propio:** el informe parcial y la v0.3.0.

## 3. Diseño

- **Arquitectura:** Fig. *Diagrama de componentes* (`docs/diagramas/componentes.png`) y
  Fig. *Diagrama de despliegue* (`despliegue.png`).
- **Modelo del dominio:** Fig. *Clases* (`clases-dominio.png`) y Fig. *Estados de la reserva*
  (`estados-reserva.png`). Los puertos `InventarioReservas` y `AlmacenOpiniones` permiten
  cambiar de almacén sin tocar el dominio.
- **Flujo principal:** Fig. *Secuencia retener → confirmar → publicar → consumir*
  (`secuencia-reserva-evento.png`).
- **Modelo de datos:** tablas `catalogo`, `viaje`, `asiento`, `reserva`, `opinion`, `evento_outbox`
  y, en la base del worker, `evento_procesado` y `notificacion` (`db/migration/`).
- **Tabla de decisiones de diseño:**

  | Decisión | Elegida | Alternativa | Por qué |
  |---|---|---|---|
  | Exclusividad | `SELECT … FOR UPDATE` + índice único | `UPDATE` condicional | Misma lógica que en memoria; dos defensas |
  | Evento de venta | Outbox en la misma transacción | Publicar directo a RabbitMQ | Evita venta sin aviso o aviso sin venta |
  | Entrega | Al menos una vez + consumidor idempotente | Exactamente una vez | Exactamente una vez no es garantizable en red |
  | Reloj | `clock_timestamp()` de la base | Reloj de cada JVM | Un solo reloj para todas las instancias |
  | Acceso a datos | JDBC con SQL visible | JPA | Se ve la consulta que da la exclusividad |
  | Base del worker | Base propia | Tablas en la base de reservas | Cada servicio es dueño de sus datos |

- **API REST:** resumen de rutas y códigos (`bus-reservas/docs/API.md`).

## 4. Implementación

- **Tecnologías y versiones:** Java 17, Spring Boot 3.5.16, PostgreSQL 16, RabbitMQ 3,
  Nginx 1.31, Docker Compose, Flyway, Testcontainers.
- **Módulos:** `bus-reservas` (2 instancias) y `notificaciones-worker`.
- **Fragmentos de código clave** (cortos, con explicación):
  1. `InventarioPostgres.retener`: bloqueo del asiento, vencimiento, conteo e inserción.
  2. `InventarioPostgres.confirmar` + `registrarEventoConfirmada`: venta y evento en una transacción.
  3. `PublicadorOutbox.publicarPendientes`: `SKIP LOCKED` y confirmación del broker.
  4. `ServicioNotificaciones.procesar`: `ON CONFLICT` y `xmax = 0` para el efecto único.
  5. `despliegue/nginx/nginx.conf`: balanceo, reintento solo si la conexión falla, rutas del laboratorio fijas.
- **Despliegue:** `docker-compose.yml`, límites de memoria y CPU (tabla de `docs/DESPLIEGUE.md`).
- **Hallazgos resueltos durante la implementación:** por ejemplo, el socket interno de Java en
  Windows con espacios en `%TEMP%`, el reloj `now()` frente a `clock_timestamp()`, el rechazo
  después del commit y el healthcheck de RabbitMQ (`check_running`).

## 5. Metodología

- **Pruebas automáticas:** 33 pruebas sin Docker, 40 `*IT` en bus-reservas y 4 en el worker,
  con PostgreSQL y RabbitMQ reales mediante Testcontainers.
- **Validación de las pruebas:** se quitó cada mecanismo (candado de carga, `FOR UPDATE`) y se
  comprobó que la prueba lo detecta.
- **Inyección de fallas:** `prueba-failover.ps1` (`stop` y `kill`), `prueba-rabbit-caido.ps1`,
  worker detenido, evento repetido y base caída.
- **Rendimiento** (`rendimiento/README.md`):
  - Escenario A (consultar, retener y liberar, sin contención) y escenario B (retener y confirmar, con semáforo).
  - Modelo cerrado: 1 hilo por usuario virtual; 1, 10, 50 y 100 usuarios; 3 repeticiones.
  - Orden de configuraciones alternado; 30 s de calentamiento de la JVM descartados; 5 s de rampa
    descartados; 30 s de medición.
  - Métricas: latencia media, p50, p95, p99, throughput, errores (5xx y timeouts); 409 y 429 aparte.
- **Entorno de prueba:** tabla a partir de `rendimiento/resultados/20261127-143523/entorno.txt`.

## 6. Resultados

- **Tabla 1 — Rendimiento, escenario A** (de `docs/informe/tabla-rendimiento.md`).
- **Tabla 2 — Rendimiento, escenario B**.
- **Figuras** (todas de `docs/informe/figuras/`): latencia media (fig1), p95 (fig2),
  throughput (fig3), tasa de errores (fig4) y confirmaciones por segundo (fig5).
- **Tabla 3 — Tolerancia a fallos:**

  | Falla | Solicitudes | Fallas | Duplicados | Recuperación |
  |---|---|---|---|---|
  | `docker stop` de una instancia (Etapa 5) | 5,356 | 0 | 0 | Inmediata |
  | `docker kill` de una instancia (verificación final) | 10,892 | 13 (0.12 %) en ~150 ms | 0 | Inmediata |
  | RabbitMQ detenido (verificación final) | 20 ventas 201/200 | 0 | 0 | Eventos publicados 31 s después de reiniciar RabbitMQ |
  | Worker detenido (verificación final) | 5 ventas 201/200 | 0 | 0 | Procesados 25 s después de reiniciarlo |

- **Tabla 4 — Exclusividad:** 1/99 en memoria, con dos pools contra PostgreSQL y por Nginx con
  dos instancias (50 y 50).
- **Verificación final desde cero** (`bus-reservas/docs/VERIFICACION.md`): tras todas las caídas,
  45 ventas confirmadas = 45 eventos = 45 notificaciones; 0 duplicados; 0 eventos pendientes.

## 7. Análisis de resultados

Base: `docs/informe/analisis-rendimiento.md`.

- El cuello de botella pasa de la instancia (83-87 % de su CPU) a PostgreSQL (hasta 97 %) con dos
  instancias: tabla de CPU.
- El escenario B escala casi 2× porque su límite es el semáforo por instancia, no la CPU.
- Comparación con la corrida de la Etapa 6, antes de RabbitMQ y del worker: las conclusiones se
  mantienen, pero los valores absolutos de A bajan entre 8 % y 17 % por los dos contenedores extra.
- `stop` frente a `kill`: apagado ordenado contra solicitudes en curso; los 409 posteriores muestran
  la incertidumbre de un POST sin respuesta.
- Defensa en profundidad: sin `FOR UPDATE` el índice rechazó 73 inserciones; con él, 0.
- **Amenazas a la validez:** una sola PC, generador de carga en el mismo equipo, límites
  artificiales y demora de pago simulada.

## 8. Conclusiones

Una por objetivo específico, cada una respaldada por un resultado concreto de la sección 6.

## 9. Recomendaciones

- Réplica de PostgreSQL con conmutación por error y réplicas de lectura para las consultas de asientos.
- Clúster de RabbitMQ con colas *quorum*.
- Clave de idempotencia en `POST /api/reservas` para que el cliente pueda reintentar sin incertidumbre.
- Autenticación (OAuth2/JWT) y autorización por reserva.
- Métricas y trazas (Micrometer, Prometheus, OpenTelemetry) y alertas para la DLQ.
- Generador de carga en otra máquina para medir sin interferencia.

## 10. Referencias (formato IEEE)

Sugerencias. Verifica cada una y agrega la fecha de acceso de las fuentes web.

1. B. Goetz, T. Peierls, J. Bloch, J. Bowbeer, D. Holmes y D. Lea, *Java Concurrency in Practice*. Boston, MA, USA: Addison-Wesley, 2006.
2. M. Kleppmann, *Designing Data-Intensive Applications*. Sebastopol, CA, USA: O'Reilly Media, 2017.
3. C. Richardson, *Microservices Patterns: With Examples in Java*. Shelter Island, NY, USA: Manning, 2018.
4. M. van Steen y A. S. Tanenbaum, *Distributed Systems*, 3.ª ed. distributed-systems.net, 2017.
5. The PostgreSQL Global Development Group, "Explicit Locking," *PostgreSQL 16 Documentation*. [En línea]. Disponible: https://www.postgresql.org/docs/16/explicit-locking.html
6. The PostgreSQL Global Development Group, "SELECT — The Locking Clause," *PostgreSQL 16 Documentation*. [En línea]. Disponible: https://www.postgresql.org/docs/16/sql-select.html
7. RabbitMQ, "Consumer Acknowledgements and Publisher Confirms." [En línea]. Disponible: https://www.rabbitmq.com/docs/confirms
8. RabbitMQ, "Dead Letter Exchanges." [En línea]. Disponible: https://www.rabbitmq.com/docs/dlx
9. NGINX, "Module ngx_http_upstream_module." [En línea]. Disponible: https://nginx.org/en/docs/http/ngx_http_upstream_module.html
10. Docker Inc., "Docker Compose." [En línea]. Disponible: https://docs.docker.com/compose/

## 11. Anexos

- **A.** Enlaces: repositorio, video y manual de despliegue (`docs/DESPLIEGUE.md`).
- **B.** Comandos para reproducir: instalación, pruebas, failover, rendimiento.
- **C.** Evidencias: `bus-reservas/evidencias/` (concurrencia, laboratorio, failover) y
  `rendimiento/resultados/<fecha>/` (resumen, control, recursos, entorno).
- **D.** Configuración: `docker-compose.yml`, `nginx.conf` y migraciones SQL.
- **E.** Diagramas en tamaño completo (`docs/diagramas/*.svg`).
