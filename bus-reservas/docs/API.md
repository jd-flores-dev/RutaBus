# API v0.5.0

Base local: `http://127.0.0.1:8080` (Nginx con Docker Compose, o la instancia única con INICIAR.bat). Cuerpos y respuestas en JSON, salvo recursos
estáticos de la web. Fechas de vencimiento en UTC (ISO 8601).

**Swagger UI:** `http://127.0.0.1:8080/swagger-ui.html` lista cada operación con sus respuestas y permite probarla desde el
navegador. La descripción OpenAPI 3 en JSON está en `/v3/api-docs`. Los avisos en vivo no son REST: viajan por sockets TCP en
el puerto 5000, con el protocolo de [docs/PROTOCOLO-SOCKETS.md](../../docs/PROTOCOLO-SOCKETS.md).

| Método | Ruta | Uso | Respuesta normal |
|---|---|---|---|
| GET | `/hola` | `instancia` (reservas-1, reservas-2 o local), `idArranque`, hilo y versión | 200 |
| GET | `/atender?cliente=A` | Ejercicio del semáforo, espera artificial de 2 s | 200 |
| GET | `/api/viajes` | Viajes de ejemplo | 200 |
| GET | `/api/viajes/{viajeId}/asientos` | Estado de cada asiento | 200 |
| POST | `/api/reservas` | Crear retención | 201 y cabecera Location |
| GET | `/api/reservas/{id}` | Consultar reserva | 200 |
| POST | `/api/reservas/{id}/confirmacion` | Confirmar con pago simulado | 200 |
| DELETE | `/api/reservas/{id}` | Cancelar una retención | 200 |
| GET | `/api/metricas` | Contadores del proceso | 200 |
| GET | `/api/actividad` | Últimas operaciones mutantes y pruebas de conectividad | 200 |
| GET | `/v3/api-docs` y `/swagger-ui.html` | Descripción OpenAPI y Swagger UI | 200 |

## Retener

```json
{"viajeId":"LIM-CAJ-01","asiento":8,"cliente":"Ana"}
```

El cliente tiene entre 1 y 60 caracteres, el asiento dentro de la capacidad del servicio (24, 36 o 48) y el viaje debe
existir. Ejemplo de forma de respuesta (identificador y fechas son variables):

```json
{
  "id": "bb94d3f4-c40f-4f92-820d-ae8077379370",
  "viajeId": "LIM-CAJ-01",
  "asiento": 8,
  "cliente": "Ana",
  "estado": "RETENIDA",
  "creadaEn": "2026-10-16T22:00:00Z",
  "venceEn": "2026-10-16T22:02:00Z"
}
```

`venceEn` indica el límite de la retención. Después de confirmar, el registro
conserva esa fecha histórica, pero la venta no vence.

## Errores

| Estado | Significado |
|---|---|
| 400 | Datos ausentes, formato incorrecto o asiento inválido |
| 404 | Viaje, reserva, empresa o escenario inexistente |
| 409 | Asiento ocupado o transición no permitida |
| 429 | No se obtuvo permiso en 5 segundos, o hay otro experimento activo |
| 503 | Interrupción de atención, fallo de una demostración, o `BD_NO_DISPONIBLE`: la base no responde (con cabecera `Retry-After: 5`) |

Todas las respuestas llevan la cabecera `X-Instancia` con el nombre de la instancia que
respondió. `/actuator/health` existe solo para los healthcheck internos: Nginx lo oculta.

```json
{"codigo":"CONFLICTO","mensaje":"Otro comprador ya retuvo o compro ese asiento."}
```

Los GET de disponibilidad no retienen asientos. Para modificar el inventario se
usan POST y DELETE. Esta versión no admite pagos reales, autenticación, reserva
de varios asientos en una operación ni claves de idempotencia al crear reservas.

## Catálogo y opiniones

GET /api/viajes devuelve 504 salidas: ocho destinos, tres empresas, tres servicios
y siete fechas a partir del día siguiente a la primera carga (en modo postgres, la
`fecha_base` guardada en la base: todas las instancias muestran las mismas fechas). Cada viaje incluye empresa,
servicio, capacidad, columnas por fila, comodidades, duración, llegada completa y
puntos esquemáticos del recorrido. No hay servicios ni precios reales contratables.

GET /api/empresas devuelve las tres empresas con promedio y cantidad de opiniones.
GET /api/empresas/{id}/opiniones devuelve promedio, total, distribución de estrellas
y las 20 opiniones más recientes. Sin votos, el total es cero; no hay puntuaciones
precargadas.

POST /api/empresas/{id}/opiniones recibe:

```json
{"clienteId":"b33c3990-a25c-4834-91d8-5e2804f621aa","autor":"Ana","estrellas":5,"comentario":"Muy cómodo"}
```

Devuelve el resumen actualizado con HTTP 200. El mismo clienteId actualiza su
opinión para esa empresa sin aumentar el conteo. Estrellas debe ser un entero
1-5, autor de 1-60 caracteres y comentario de hasta 400; se rechazan decimales.
Una empresa desconocida devuelve 404. El clienteId no constituye autenticación.


## Laboratorio de concurrencia

GET /api/laboratorio devuelve version, ocupado y seis escenarios disponibles.
POST /api/laboratorio/{escenario} ejecuta un escenario y devuelve HTTP 200.
No necesita cuerpo. Escenarios: reservas, deadlock, pool, semaforo, embarque, cola.

Ejemplo en PowerShell:

~~~powershell
Invoke-RestMethod -Method Post http://127.0.0.1:8080/api/laboratorio/deadlock
~~~

La respuesta contiene version, id, fecha, escenario, titulo, mecanismo, correcto,
resumen, duracionMs, metricas, eventos y codigo.
Los eventos incluyen orden, ms, hilo, accion, detalle y fase.
Las referencias codigo incluyen archivo relativo a la raíz y texto para buscar.

correcto=true significa que se verificó el resultado esperado del experimento;
la doble aceptación de la variante vulnerable es intencional y no se aplica al
inventario de viajeros. Una condición no satisfecha devuelve correcto=false.
Una excepción no controlada por el experimento devuelve 503 y queda registrada
en la consola. Se cierran sus trabajadores y se libera el permiso de ejecución.

El servidor admite un experimento a la vez; otro POST durante su ejecución
recibe 429. Las reservas normales siguen operativas.
No se guardan resultados permanentemente: el cliente debe exportarlos.
La versión del portal tiene tres permisos de atención por defecto; el escenario
semaforo usa siempre su propio Semaphore(3) y diez clientes.

## Efectos asíncronos de confirmar (modo postgres)

`POST /api/reservas/{id}/confirmacion` responde cuando la venta está guardada. En la misma
transacción queda un evento `ReservaConfirmada` en el outbox; en menos de un segundo se
publica en RabbitMQ (exchange `rutabus.eventos`, clave `reserva.confirmada`) y el worker
registra la notificación simulada. Repetir la confirmación no crea otro evento.

Cuerpo del evento (`messageId` del mensaje = `eventoId`):

```json
{"version":1,"eventoId":"5da82531-…","tipo":"ReservaConfirmada","reservaId":"03ea16ad-…",
 "cliente":"Ana","viajeId":"LIM-PIU-1-2-D3","asiento":11,"destino":"Piura","empresaId":"brisa",
 "fecha":"2026-12-01","salida":"15:00","precio":135.00,"confirmadaEn":"2026-11-27T16:47:41.331195Z"}
```
