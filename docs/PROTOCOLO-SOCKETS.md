# Protocolo de sockets TCP — RutaBus 0.5.0

El servidor de reservas acepta conexiones TCP en el **puerto 5000**. Las usa el
[cliente de escritorio](../cliente-escritorio/README.md), y cualquier programa que hable este protocolo puede
usarlas también. Por esta vía se opera igual que por la API REST, que está descrita en Swagger UI:
`http://127.0.0.1:8080/swagger-ui.html`. Además, por la misma conexión llegan los **avisos en vivo**: cada
cambio de un asiento llega al instante, sin consultar de nuevo.

Ni el socket ni el cliente duplican la lógica de reserva. Cada comando llama a `ServicioReservas`, el mismo
que usan el portal y la API REST: la misma sección crítica, `SELECT … FOR UPDATE`, el índice único, el
semáforo de pagos y el outbox.

## 1. Formato

- **Un mensaje es una línea JSON**, en UTF-8, terminada en `\n` (se acepta `\r\n`). Las líneas vacías se
  ignoran.
- **Pedido del cliente:** un objeto con `comando` y los campos de ese comando. **`id` es opcional** y vuelve
  tal cual en la respuesta. Sirve porque entre dos respuestas pueden llegar avisos.

  ```json
  {"comando":"RETENER","id":"2","viajeId":"LIM-ICA-01","asiento":7,"cliente":"Ana"}
  ```

- **Respuesta del servidor:** `tipo` es `OK` (con `datos`) o `ERROR` (con `codigo` y `mensaje`). Siempre
  incluye el `comando` y el `id` del pedido.

  ```json
  {"tipo":"OK","comando":"RETENER","id":"2","datos":{"id":"f3e2807a-86b6-4db7-80f5-ebcba99014f5","viajeId":"LIM-ICA-01","asiento":7,"cliente":"Ana","estado":"RETENIDA","creadaEn":"2026-12-11T22:24:14.066330Z","venceEn":"2026-12-11T22:26:14.066330Z"}}
  {"tipo":"ERROR","comando":"RETENER","id":"3","codigo":"CONFLICTO","mensaje":"Otro comprador ya retuvo o compro ese asiento."}
  ```

- **Fechas:** ISO-8601 en UTC, igual que en la API REST.
- **Mayúsculas:** el comando no las distingue (`hola` = `HOLA`).

## 2. Comandos

| Comando | Campos | `datos` de la respuesta OK |
|---|---|---|
| `HOLA` | — | `{"protocolo":1,"instancia":"reservas-1","version":"0.5.0","conexion":1,"hilo":"socket-lector-1"}` |
| `VIAJES` | `destino` y `fecha` (`AAAA-MM-DD`), los dos opcionales | Lista de viajes (los mismos campos que `GET /api/viajes`) |
| `ASIENTOS` | `viajeId` | `[{"numero":1,"estado":"DISPONIBLE","venceEn":null}, …]` |
| `SUSCRIBIR` | `viajeId` | `{"viajeId":…,"asientos":[…]}`: el estado actual, y desde ese momento los avisos de ese viaje |
| `DESUSCRIBIR` | `viajeId` | `{"viajeId":…}` |
| `RETENER` | `viajeId`, `asiento` (entero), `cliente` | La reserva, en estado `RETENIDA` y con `venceEn` |
| `CONFIRMAR` | `reservaId` | La reserva, en estado `CONFIRMADA` (pago simulado, limitado por el semáforo) |
| `CANCELAR` | `reservaId` | La reserva, en estado `CANCELADA`; el asiento queda libre |
| `CONSULTAR` | `reservaId` | La reserva: `RETENIDA`, `CONFIRMADA`, `CANCELADA` o `EXPIRADA` |
| `PING` | — | `"PONG"` (el cliente comprueba que el servidor responde) |
| `PONG` | — | No tiene respuesta: es la del cliente al `PING` del servidor |
| `SALIR` | — | `{"mensaje":"Conexion cerrada por el cliente."}`, luego `ADIOS` y el servidor cierra |

**`SUSCRIBIR` primero suscribe y después lee los asientos.** Un cambio que ocurra entre los dos pasos llega como
aviso, así que nunca se pierde. A veces el mismo cambio viene en la foto y también como aviso; no importa,
porque cada aviso trae el estado completo del asiento. Una conexión puede mirar hasta **20 viajes** a la vez.

## 3. Mensajes que envía el servidor sin que se los pidan

| Mensaje | Cuándo |
|---|---|
| `{"tipo":"ASIENTO_CAMBIO","viajeId":"LIM-ICA-01","asiento":7,"estado":"RETENIDO","venceEn":"2026-12-11T22:26:14.066330Z"}` | Un asiento de un viaje suscrito cambia de estado: `RETENIDO` (con `venceEn`), `VENDIDO` o `DISPONIBLE` (al liberarse o vencer). **No lleva el nombre del pasajero ni el id de la reserva** |
| `{"tipo":"RESINCRONIZAR","viajeId":"LIM-ICA-01"}` | La instancia perdió por un momento la conexión con PostgreSQL y pudo haberse perdido algún aviso. El cliente vuelve a pedir `ASIENTOS` |
| `{"tipo":"PING"}` | Cada 15 s. El cliente contesta `{"comando":"PONG"}` |
| `{"tipo":"ADIOS","motivo":"el servidor se esta apagando; vuelve a conectarte"}` | Justo antes de cerrar: por el apagado ordenado de la instancia (el del ejemplo), por `SALIR` (`"hasta luego"`) o por una línea demasiado larga (`"linea demasiado larga"`) |

**Cómo llega un cambio de una instancia a otra.** La transacción que cambia el asiento ejecuta `pg_notify` en
el canal `rutabus_asientos`. PostgreSQL entrega el aviso **solo si la transacción se confirma**, y lo entrega a
todas las instancias, que lo escuchan con `LISTEN`. Cada instancia reenvía el aviso a sus clientes suscritos.
Así, un cliente conectado a `reservas-1` ve al instante lo que se vendió en `reservas-2`.

## 4. Códigos de error

| Código | Significado |
|---|---|
| `INVALIDO` | Falta un campo o tiene un tipo incorrecto: `asiento` no es entero, `reservaId` no es un UUID, más de 20 suscripciones… |
| `NO_ENCONTRADO` | El viaje o la reserva no existe |
| `CONFLICTO` | El asiento ya está apartado o vendido, o la reserva ya no está vigente (venció, se confirmó o se canceló) |
| `SATURADO` | No hubo permiso de pago a tiempo (semáforo de pagos), o el servidor no tiene cupo de conexiones (ver §5) |
| `INTERRUMPIDO` | La operación se interrumpió mientras esperaba (apagado de la instancia) |
| `BD_NO_DISPONIBLE` | PostgreSQL no responde. Es temporal: intenta de nuevo en unos segundos |
| `FORMATO_INVALIDO` | La línea no es JSON, falta `comando` o el comando no existe. La conexión sigue abierta |
| `INTERNO` | Error inesperado del servidor; queda en su registro |

## 5. Límites y concurrencia del servidor

| Límite | Valor | Qué pasa al superarlo |
|---|---|---|
| Conexiones simultáneas por instancia | 50 (`reservas.sockets.max-conexiones`) | Un `Semaphore` limita los cupos. Sin cupo, el servidor envía una línea `ERROR` con `SATURADO` y cierra: `El servidor alcanzo su maximo de 50 conexiones…` |
| Largo de una línea | 8192 bytes | `ERROR` con `FORMATO_INVALIDO`, luego `ADIOS` y cierre: ya no se sabe dónde empieza la línea siguiente |
| Cola de salida por cliente | 256 mensajes | El cliente no está leyendo (cliente lento o red colgada): se le desconecta, sin frenar a los demás |
| Silencio | 45 s sin recibir nada | La conexión se da por muerta y se cierra. Como el servidor envía `PING` cada 15 s, un cliente sano nunca llega a ese límite |

Cada conexión tiene dos tareas en pools fijos:
- **El lector** (`socket-lector-N`) lee las líneas y atiende cada comando.
- **El escritor** (`socket-escritor-N`) es el consumidor de la cola de salida: escribe en el socket las
  respuestas y los avisos.

Así, un cliente lento solo llena su propia cola. Al apagarse la instancia (`docker compose stop`), el servidor
deja de aceptar conexiones, despide a cada cliente con `ADIOS` y cierra. El cliente de escritorio se reconecta
solo, y Nginx lo envía a la otra instancia.

**Con Docker Compose**, Nginx (módulo `stream`) recibe el puerto 5000 y reparte **cada conexión** entre
`reservas-1` y `reservas-2` en round-robin. Una conexión se queda en la instancia que le tocó; `HOLA` dice cuál
es. El puerto se publica con la misma variable que la web: `HTTP_ESCUCHA` (por defecto `127.0.0.1`). Para abrirlo
a la red local, ver [DESPLIEGUE.md](DESPLIEGUE.md), sección 8.

## 6. Prueba manual desde la terminal

**¿El puerto responde?**

```powershell
Test-NetConnection 127.0.0.1 -Port 5000      # TcpTestSucceeded : True
```

**`scripts\probar-sockets.ps1`** es un cliente mínimo. Envía cada pedido, muestra todo lo que llega (verde para
OK, rojo para ERROR, amarillo para los avisos) y contesta solo el `PING`.

```powershell
.\scripts\probar-sockets.ps1                                    # HOLA: qué instancia atiende
.\scripts\probar-sockets.ps1 -Pedidos '{"comando":"VIAJES","destino":"Ica","fecha":"2026-11-28"}'
.\scripts\probar-sockets.ps1 -Interactivo                       # escribes cada línea JSON a mano
.\scripts\probar-sockets.ps1 -Servidor 192.168.1.20             # contra el servidor desde otra PC
```

**Ver un aviso en vivo con dos terminales.** En la primera:

```powershell
.\scripts\probar-sockets.ps1 -Escuchar LIM-ICA-01 -Segundos 120
```

En la segunda, aparta un asiento libre de ese viaje:

```powershell
.\scripts\probar-sockets.ps1 -Pedidos '{"comando":"RETENER","id":"1","viajeId":"LIM-ICA-01","asiento":9,"cliente":"Ana"}'
```

En la primera terminal aparece al instante, aunque cada terminal la atienda otra instancia:

```
<< {"tipo":"ASIENTO_CAMBIO","viajeId":"LIM-ICA-01","asiento":9,"estado":"RETENIDO","venceEn":"…"}
```

Al confirmar con `CONFIRMAR` llega `VENDIDO`. Si en cambio la reserva vence, a los 2 minutos llega `DISPONIBLE`.
Si la segunda terminal vuelve a pedir el mismo asiento, recibe `CONFLICTO`.

**Errores de formato:** sin cerrar la conexión, el servidor responde:

```
>> no es json
<< {"tipo":"ERROR","codigo":"FORMATO_INVALIDO","mensaje":"El mensaje no es un JSON valido."}
>> {"comando":"BAILAR","id":"5"}
<< {"tipo":"ERROR","comando":"BAILAR","id":"5","codigo":"FORMATO_INVALIDO","mensaje":"Comando desconocido: BAILAR."}
>> {"comando":"RETENER","id":"6","viajeId":"LIM-ICA-01"}
<< {"tipo":"ERROR","comando":"RETENER","id":"6","codigo":"INVALIDO","mensaje":"Falta el campo \"asiento\" (numero entero)."}
```

Todos los ejemplos de este documento son respuestas reales del servidor 0.5.0 con Docker Compose.
