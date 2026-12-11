# RutaBus — cliente de escritorio

Programa Swing para la **PC cliente** de la arquitectura cliente-servidor. Se conecta por la red al
servidor de reservas (la PC con `docker compose up`, o con `INICIAR.bat` en modo memoria). Lista los viajes,
muestra el mapa de asientos **actualizado en vivo** y permite apartar, confirmar o liberar un asiento.

## Requisitos

- **Java 17 o superior** en la PC cliente (por ejemplo [Temurin 17](https://adoptium.net/temurin/releases/?version=17)).
  No hace falta Maven, Docker ni el código fuente.
- La PC servidor debe aceptar conexiones de la red: `HTTP_ESCUCHA=0.0.0.0` en su `.env` y los puertos
  **8080** y **5000** abiertos en su firewall (ver [docs/DESPLIEGUE.md](../docs/DESPLIEGUE.md), sección 8).
- Las dos PC deben estar en la misma red. Algunas redes Wi-Fi (por ejemplo, la de la universidad) aíslan a los
  equipos entre sí; en ese caso usa el hotspot de un celular o un router propio.

## Compilar (PC de desarrollo)

```powershell
cd cliente-escritorio
.\COMPILAR-CLIENTE.bat        # pruebas y ejecutable\rutabus-cliente-0.5.0.jar (unos 2.4 MB)
```

Sin el `.bat`: `.\mvnw.cmd clean verify` deja el `.jar` en `target\`.

## Ejecutar

En la misma PC:

```powershell
.\INICIAR-CLIENTE.bat                 # propone el último servidor usado (la primera vez, 127.0.0.1)
.\INICIAR-CLIENTE.bat 192.168.1.20    # con la IP del servidor ya escrita
```

**En otra PC:** copia a una misma carpeta (con un USB o por la red) estos dos archivos y abre el `.bat`:

```
rutabus-cliente-0.5.0.jar
INICIAR-CLIENTE.bat
```

El `.bat` comprueba que haya Java 17 o superior y, si falta, indica dónde descargarlo. Sin el `.bat`
(Windows, Linux o macOS): `java -jar rutabus-cliente-0.5.0.jar [servidor] [puertoWeb] [puertoSockets]`.
Con `java -jar` los errores se ven en la consola, lo que sirve para diagnosticar problemas.

## Uso

1. **Conectar:** escribe la IP de la PC servidor (en esa PC: `ipconfig` → "Dirección IPv4"). Usa "Probar
   conexión" antes de entrar: revisa por separado la web y la API REST (8080) y los sockets (5000). Si solo
   falla uno, es el firewall de ese puerto.
2. **Elegir un viaje** de la lista; puedes filtrarla por destino y fecha.
3. **Elegir un asiento libre**, escribir el nombre del pasajero y pulsar **Apartar**. Corre la cuenta
   regresiva para confirmar.
4. **Confirmar y pagar** (el pago es simulado) muestra el comprobante, que se puede imprimir o guardar como PDF.
   **Liberar** devuelve el asiento.

En la barra superior se ve la conexión y **qué instancia atiende** (`reservas-1` o `reservas-2`, según a
cuál envió Nginx la conexión). Abajo aparece el último aviso en vivo recibido.

| Estado | Cómo se ve |
|---|---|
| Disponible | Blanco |
| Tu selección | Azul con ✓ |
| Apartado por ti | Amarillo con borde azul grueso e insignia "TÚ"; el tooltip muestra el tiempo restante |
| Apartado por otro | Amarillo con borde discontinuo |
| Vendido | Gris rayado, con el número tachado |

## Cómo funciona

**Socket TCP para todo.** El cliente abre **una** conexión al puerto 5000 y por ella pide los viajes, los
asientos y las operaciones de reserva, y recibe los avisos `ASIENTO_CAMBIO`. Las razones:

- Un solo canal ordenado: las respuestas y los avisos llegan por la misma conexión, en orden.
- Una instancia atiende toda la sesión, así que la barra puede mostrar cuál es.
- REST solo se usa en "Probar conexión" (`GET /hola`), para comprobar también el puerto 8080.

La lógica de reserva no se duplica. El servidor atiende cada comando con el mismo `ServicioReservas`
del portal web: `FOR UPDATE`, índice único, semáforo de pagos y outbox.

**Hilos del cliente:**

| Hilo | Qué hace |
|---|---|
| Hilo de Swing (EDT) | Solo dibuja. Es el único que toca el estado de la pantalla (viajes, mapa, reserva), por eso no necesita locks |
| `lector-socket` | Lee una línea JSON tras otra. Una respuesta completa el `CompletableFuture` del pedido con ese `id`. Un aviso pasa a Swing con `SwingUtilities.invokeLater`. Contesta `PONG` a cada `PING`. Nunca se bloquea en otra cosa |
| `operaciones` | Envía los pedidos y espera sus respuestas, con un límite de tiempo. Así la ventana no se congela, ni siquiera durante la demora simulada del pago |
| `reconexion` | Si se corta la conexión (`ADIOS`, error, o 45 s sin recibir nada), reintenta tras 1, 2, 4 y luego cada 5 s. Al volver envía `HOLA`, se vuelve a suscribir al viaje que estabas viendo (la respuesta trae el mapa al día) y consulta tu reserva |
| `javax.swing.Timer` | La cuenta regresiva de cada segundo |

**No se pierde ningún aviso.** El servidor registra la suscripción *antes* de leer los asientos, así que un
aviso puede llegar antes que la foto del mapa. Mientras se espera la foto, el cliente guarda los avisos de
ese viaje y, al llegar la foto, los aplica encima. Entregar los avisos y la foto se hace bajo el mismo lock:
cada aviso queda dentro de la foto o llega después de ella.

**Mensajes claros:**

| Código | Mensaje |
|---|---|
| `CONFLICTO` | "Ese asiento acaba de ser apartado por otro pasajero" (al apartar) o "Tu reserva ya no está vigente" (al confirmar o liberar) |
| `SATURADO` | El servicio está saturado; intenta en unos segundos |
| `BD_NO_DISPONIBLE` | El servidor no puede acceder a su base de datos |
| Sin conexión | El cliente se está reconectando; la barra muestra el motivo y el próximo intento |

Si cierras el cliente con un asiento apartado sin confirmar, el asiento sigue apartado hasta que vence.
Al abrir el cliente otra vez se recupera esa reserva, con su cuenta regresiva.

## Pruebas

`.\mvnw.cmd clean verify`: 18 pruebas sin pantalla, contra un servidor TCP de prueba (`ServidorFalso`).

- **Respuestas y avisos:** cada respuesta llega a su pedido aunque haya avisos intercalados, también con 8
  hilos pidiendo a la vez. Los avisos llegan en orden.
- **Conexión viva:** cada `PING` recibe su `PONG`. Un pedido sin respuesta termina por tiempo sin cerrar la
  conexión. Los errores llegan con su código.
- **Caída del servidor:** si el servidor cierra, los pedidos pendientes fallan. El cliente se reconecta a otra
  instancia, vuelve a suscribirse y consulta su reserva.
- **Avisos del servidor:** un aviso que llega antes que la foto no se pierde. `RESINCRONIZAR` vuelve a pedir
  los asientos. Un servidor saturado o apagado se informa y se reintenta.
- **Pantalla sin ventanas:** el mapa aplica los avisos y distingue los 5 estados. Hay un mensaje claro para
  cada código de error.
