# RutaBus: reservas de pasajes concurrentes y distribuidas

Sistema de reservas de pasajes de bus hecho para el curso de **Programación Concurrente y
Distribuida**. Varios compradores compiten por el mismo asiento desde dos servidores
distintos y **nunca se vende un asiento dos veces**. Cada venta confirmada genera un
evento que un servicio independiente convierte en una notificación, aunque un componente esté caído.

- **Versión:** 0.5.0 · Java 17 · Spring Boot 3.5 · PostgreSQL 16 · RabbitMQ 3 · Nginx · Docker Compose
- **Video de demostración:** _(pendiente)_ → `<pegar aquí el enlace de YouTube o Drive>`
- **Informe:** _(pendiente)_ → `<pegar aquí el enlace o la ruta del PDF>`

![Diagrama de componentes](docs/diagramas/componentes.png)

## Qué demuestra

| Tema | Cómo se resuelve | Dónde verlo |
|---|---|---|
| Exclusividad de un asiento entre JVM distintas | `SELECT … FOR UPDATE` sobre la fila del asiento + índice único parcial como segunda defensa | `InventarioPostgres`, `V1__inventario.sql` |
| Concurrencia dentro de una JVM | `ReentrantLock`, `Semaphore`, pools, `CyclicBarrier`, productor-consumidor, deadlock detectado | Laboratorio (`/laboratorio.html`) |
| Balanceo y tolerancia a fallos | Nginx reparte entre dos instancias; si una cae, la otra sigue | `scripts/prueba-failover.ps1` |
| Mensajería asíncrona sin perder eventos | Patrón *outbox*: venta y evento en la misma transacción; publicador con confirmación del broker | `PublicadorOutbox`, `scripts/prueba-rabbit-caido.ps1` |
| Entrega "al menos una vez" con efecto único | El worker registra cada `evento_id` con clave primaria; un evento repetido no se notifica dos veces | `notificaciones-worker` |
| Rendimiento medido | 1, 10, 50 y 100 usuarios × 3 repeticiones, 1 contra 2 instancias | `rendimiento/`, `docs/informe/` |
| Cliente-servidor en red con avisos en vivo | Servidor de sockets TCP (un hilo lector y uno escritor por conexión, en pools; `Semaphore` de cupos); `LISTEN/NOTIFY` de PostgreSQL lleva cada cambio a todas las instancias | `ServidorSockets`, `EscuchaPostgres`, `cliente-escritorio/` |

## Instalación rápida (Docker)

Requisitos: **Docker Desktop** (con WSL2 en Windows) y unos 4 GB de memoria libre para Docker.
El manual completo, con la solución de problemas, está en [docs/DESPLIEGUE.md](docs/DESPLIEGUE.md).

```powershell
git clone https://github.com/jd-flores-dev/RutaBus.git RutaBus
cd RutaBus
copy .env.example .env        # y cambia las tres claves
docker compose build          # la primera vez tarda unos minutos
docker compose up -d --wait
```

| Qué | Dirección |
|---|---|
| Portal de viajes | http://127.0.0.1:8080 |
| Laboratorio de concurrencia | http://127.0.0.1:8080/laboratorio.html |
| Qué instancia respondió | http://127.0.0.1:8080/hola (alterna `reservas-1` / `reservas-2`) |
| API REST en Swagger UI | http://127.0.0.1:8080/swagger-ui.html (descripción OpenAPI en `/v3/api-docs`) |
| Sockets TCP del cliente de escritorio | `127.0.0.1:5000` ([protocolo](docs/PROTOCOLO-SOCKETS.md)) |
| Consola de RabbitMQ | http://127.0.0.1:15672 (usuario `rutabus`, clave de `.env`) |

Para apagarlo: `docker compose down`. Para borrar también los datos: `docker compose down -v`.

### Sin Docker (una sola instancia en memoria)

Con un JDK 17 o superior, `bus-reservas\COMPILAR.bat` y luego `bus-reservas\INICIAR.bat`.
Es el modo de la versión 0.3.0: sin base de datos ni mensajería. Detalles en
[bus-reservas/README.md](bus-reservas/README.md).

## Arquitectura cliente-servidor

Una PC hace de **servidor** y las demás son **clientes** en la misma red local:

- **El servidor** levanta el stack con Docker Compose. Nginx publica dos puertos y reparte cada pedido o
  conexión entre `reservas-1` y `reservas-2`:
  - el **8080**, para el portal web y la API REST;
  - el **5000**, para los sockets TCP.
- **PostgreSQL y RabbitMQ** solo escuchan en `127.0.0.1` del servidor: ninguna otra PC llega a ellos.
- **Los clientes** usan el [cliente de escritorio](cliente-escritorio/README.md), una aplicación Swing que solo
  necesita Java 17 y la IP del servidor. Un navegador o un celular también puede abrir el portal.

![Despliegue cliente-servidor en la red local](docs/diagramas/despliegue.png)

Cada cliente de escritorio abre **una conexión TCP** y se **suscribe** al viaje que está mirando. Cuando otro
cliente aparta, compra o libera un asiento de ese viaje, el servidor le envía un aviso `ASIENTO_CAMBIO` y su
mapa cambia sin recargar.

- **Aunque los clientes estén en instancias distintas:** la transacción que cambia el asiento ejecuta
  `pg_notify`. PostgreSQL entrega el aviso a todas las instancias, que lo escuchan con `LISTEN`, y solo si la
  transacción se confirmó.
- **Si los dos piden el mismo asiento a la vez,** gana uno y el otro recibe `CONFLICTO`. Es la misma sección
  crítica que en la web (`SELECT … FOR UPDATE` e índice único): el socket no duplica la lógica de reserva.
- **Si se detiene la instancia que atendía a un cliente,** este pasa a "Reconectando…" y en 1 a 3 s queda
  conectado a la otra instancia, con el mapa al día.

**Dos clientes en el mismo viaje:** B ve al instante el asiento que apartó A (medido: 55–120 ms en la misma PC).

![Dos ventanas del cliente de escritorio: A apartó un asiento y B lo ve apartado por otro](docs/capturas/cliente-dos-ventanas.jpg)

| B compra un asiento y A lo ve vendido | Diálogo de conexión |
|---|---|
| ![El cliente A ve vendido el asiento que compró B; B ve su comprobante](docs/capturas/cliente-venta-en-vivo.jpg) | ![Diálogo de conexión con la prueba de los dos puertos](docs/capturas/cliente-conexion.jpg) |

**Reconexión:** se detiene la instancia que atendía y el cliente pasa a la otra.

![El cliente muestra Reconectando y luego queda conectado a la otra instancia](docs/capturas/cliente-reconexion.jpg)

Para probarlo con otras PCs:

```powershell
# En la PC servidor (PowerShell en la carpeta del proyecto):
$env:HTTP_ESCUCHA = "0.0.0.0"; docker compose up -d --wait   # o HTTP_ESCUCHA=0.0.0.0 en .env
.\scripts\abrir-red-local.ps1      # revisa la red, abre 8080 y 5000 en el firewall (perfil Privado) y muestra la IP
# En cada PC cliente: INICIAR-CLIENTE.bat y escribir la IP del servidor
```

- Detalles y solución de problemas: [DESPLIEGUE.md, sección 8](docs/DESPLIEGUE.md).
- Comandos, mensajes y prueba manual desde la terminal: [PROTOCOLO-SOCKETS.md](docs/PROTOCOLO-SOCKETS.md).
- Al terminar: `.\scripts\cerrar-red-local.ps1`.

## Interfaz

- **Lista de salidas antes del mapa de asientos:** cada salida muestra empresa, salida y llegada,
  servicio, precio y asientos libres ("¡Quedan N asientos!" o "Agotado"). Se ordena por precio u
  hora en ambos sentidos. El mapa de asientos aparece recién al elegir una salida.
- **Comprobante de reserva:** con la reserva confirmada, "Ver comprobante" muestra código, pasajero,
  ruta, fecha, hora, empresa, asiento y precio, y se imprime o guarda en PDF desde el navegador.
  Lleva el aviso "Comprobante de reserva — no válido como boleta de venta".
- **Temas Claro, Oscuro y Alto contraste** en el portal y el laboratorio. La primera vez sigue la
  preferencia del sistema; la elección se guarda en el navegador.
- **"Mi reserva"** muestra el estado de la reserva de esta pestaña: "Apartado · m:ss" o "Confirmada".

| Lista de salidas (Claro) | Asientos (Oscuro) |
|---|---|
| ![Lista de salidas con asientos libres](docs/capturas/lista-salidas-claro.jpg) | ![Mapa de asientos en tema oscuro](docs/capturas/asientos-oscuro.jpg) |
| **Comprobante de reserva** | **Portal en Alto contraste** |
| ![Comprobante de reserva](docs/capturas/comprobante.jpg) | ![Portal en tema de alto contraste](docs/capturas/portal-alto-contraste.jpg) |

## Pruebas

```powershell
cd bus-reservas
.\mvnw.cmd clean verify                 # 48 pruebas, sin Docker
.\mvnw.cmd clean verify -Pintegracion   # además 44 pruebas *IT con PostgreSQL y RabbitMQ reales (Testcontainers)
cd ..\notificaciones-worker
.\mvnw.cmd clean verify -Pintegracion   # 4 pruebas *IT del worker
cd ..\cliente-escritorio
.\mvnw.cmd clean verify                 # 18 pruebas del cliente de escritorio contra un servidor TCP de prueba
```

Con el sistema levantado (`docker compose up -d --wait`):

| Script | Qué comprueba |
|---|---|
| `bus-reservas\PRUEBA_CONCURRENCIA.bat` | 100 solicitudes al mismo asiento por Nginx: 1 respuesta 201, 99 respuestas 409 y el reparto por instancia |
| `bus-reservas\PRUEBAS_LABORATORIO.bat` | Las 6 demostraciones del laboratorio |
| `scripts\prueba-failover.ps1 [-Modo kill]` | Una instancia cae bajo carga: el servicio sigue y no hay asientos duplicados |
| `scripts\prueba-rabbit-caido.ps1` | Con RabbitMQ caído se sigue vendiendo; los eventos salen al volver |
| `scripts\prueba-e2e.ps1` | Recorrido completo: venta → evento → notificación, más las consultas de control |
| `scripts\prueba-rendimiento.ps1` | Matriz de rendimiento (unos 35 min). Ver [rendimiento/README.md](rendimiento/README.md) |

Para usar el sistema desde otras PCs de la red local, `scripts\abrir-red-local.ps1` revisa la red y crea
las reglas del firewall (solo redes privadas), y `scripts\cerrar-red-local.ps1` las quita. Ver
[docs/DESPLIEGUE.md](docs/DESPLIEGUE.md), sección 8.

## Resultados principales

- **1/99** con 100 solicitudes simultáneas al mismo asiento, repartidas entre dos instancias.
- **Verificación final desde cero:** tras caídas de una instancia, de RabbitMQ y del worker,
  45 ventas confirmadas = 45 eventos = 45 notificaciones.
- **0 duplicados** en todas las pruebas, incluida la caída abrupta de una instancia bajo carga
  (13 fallas en ~150 ms de 10,892 solicitudes; 0 fallas con apagado ordenado).
- **Escenario con pagos:** dos instancias confirman **2.06×** más por segundo que una (7.2 → 14.8/s).
- **Escenario sin contención:** la ganancia es de 1.15-1.19× porque el cuello de botella pasa a
  PostgreSQL (97 % de su CPU). Cero errores y cero duplicados en 42 corridas.
  El análisis está en [docs/informe/analisis-rendimiento.md](docs/informe/analisis-rendimiento.md).

![Confirmaciones por segundo](docs/informe/figuras/fig5-confirmaciones.png)

## Estructura

```
RutaBus/
├─ bus-reservas/            servicio de reservas (Spring Boot) y laboratorio; corre en 2 instancias
├─ notificaciones-worker/   consumidor de eventos con su propia base de datos
├─ cliente-escritorio/      cliente Swing para otra PC: se conecta por sockets TCP (puerto 5000)
├─ despliegue/              configuración de Nginx, RabbitMQ y PostgreSQL
├─ scripts/                 pruebas (failover, RabbitMQ caído, sockets, rendimiento), red local y diagramas
├─ rendimiento/             generación de gráficos y resultados medidos
├─ docs/                    despliegue, sustentación, diagramas UML e insumos del informe
└─ docker-compose.yml
```

## Documentación

- [Manual de despliegue](docs/DESPLIEGUE.md)
- [Guion de grabación del video](docs/DEMO-RED.md): escenas, cómo grabar dos PCs a la vez, plan B y problemas frecuentes
- [Demostraciones de respaldo y preguntas probables](docs/SUSTENTACION.md)
- [Diagramas UML](docs/diagramas/): componentes, despliegue en red local, secuencias (reserva con evento; asiento en vivo entre dos clientes), clases y estados (fuentes PlantUML en `src/`)
- [Protocolo de sockets TCP](docs/PROTOCOLO-SOCKETS.md) y API REST en Swagger UI (`/swagger-ui.html` con el servidor levantado)
- [Esquema del informe](docs/informe/ESQUEMA.md), [tabla](docs/informe/tabla-rendimiento.md) y [figuras](docs/informe/figuras/) de rendimiento
- Módulo de reservas: [arquitectura](bus-reservas/docs/ARQUITECTURA.md), [API](bus-reservas/docs/API.md),
  [laboratorio](bus-reservas/docs/LABORATORIO.md), [verificación](bus-reservas/docs/VERIFICACION.md)
- [Cliente de escritorio](cliente-escritorio/README.md): cómo compilarlo y ejecutarlo en otra PC (requiere Java 17)

## Límites conocidos

- PostgreSQL, RabbitMQ y Nginx son una sola copia: el sistema tolera la caída de una instancia
  de reservas, de RabbitMQ o del worker, pero no la de la base de datos ni la de Nginx.
- Sin autenticación: conocer el UUID de una reserva permite operar sobre ella.
- El protocolo de sockets y la API viajan en texto plano (sin TLS): están pensados para una red
  local de confianza, no para Internet.
- Pagos y notificaciones son simulados; las empresas y los viajes son ficticios.
- El catálogo cubre 7 días desde la primera carga; `docker compose down -v` lo renueva y **borra los datos**.
- Las mediciones de rendimiento se hicieron en una sola PC, compartida con el generador de carga.

## Autoría y licencia

Integrantes:

- Flores Tito Juan Diego
- Huamani Carhuapoma Jharley
- Mendoza Mendoza Alexis

Curso de Programación Concurrente y Distribuida, 2026. Licencia [MIT](LICENSE).
