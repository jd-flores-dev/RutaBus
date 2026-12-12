# Guion de grabación del video — RutaBus 0.5.0

Guía para grabar el video de la entrega: los tres integrantes aparecen en cámara explicando, y la demostración
usa **una PC servidor y dos PCs cliente** en la misma red. El video se sube a YouTube y acompaña al informe.

- **Duración objetivo:** 6 min 25 s (entre 5 y 7 minutos). Si el profesor pidió otra duración, ajusta las escenas
  5 y 8 primero.
- **Se graba por escenas sueltas,** no de corrido. Cada escena se puede repetir sin rehacer las demás.
- Las preguntas probables y las demostraciones de respaldo están en [SUSTENTACION.md](SUSTENTACION.md).

## 1. Quién hace qué

El reparto es una propuesta: cámbienlo si quieren, pero que **los tres hablen y salgan en cámara**.

| Integrante | PC | Escenas en las que habla |
|---|---|---|
| Juan Diego | **PC 1, servidor:** Docker, terminal | 1, 2, 6, 7, 9, 10 |
| Jharley | **PC 2, cliente A** | 1, 3, 5, 6, 7, 10 |
| Alexis | **PC 3, cliente B** | 1, 4, 8, 10 |

**Material**

- [ ] 3 PCs con cargador. La PC 1, con Docker Desktop; la 2 y la 3, con **Java 17 o superior**.
- [ ] USB con `rutabus-cliente-0.5.0.jar`, `INICIAR-CLIENTE.bat` y el instalador de
      [Temurin 17](https://adoptium.net/temurin/releases/?version=17).
- [ ] OBS Studio instalado en las tres PCs.
- [ ] Un celular con trípode o apoyo fijo, y otro que pueda dar hotspot.
- [ ] Un micrófono o unos audífonos con micrófono por persona, si hay.

## 2. Escenas

| # | Tiempo | Dura | Criterio | Habla | Qué se ve |
|---|---|---|---|---|---|
| 1 | 0:00 – 0:30 | 30 s | Presentación | Los tres | Los tres en cámara |
| 2 | 0:30 – 1:10 | 40 s | Arquitectura con UML | Juan Diego | Diagramas, con su cámara en una esquina |
| 3 | 1:10 – 1:45 | 35 s | Comunicación en red | Jharley | **PC 2 y PC 3 lado a lado:** el aviso en vivo |
| 4 | 1:45 – 2:35 | 50 s | Concurrencia | Alexis | Los dos clientes piden el mismo asiento; `PRUEBA_CONCURRENCIA`; código |
| 5 | 2:35 – 3:00 | 25 s | Concurrencia | Jharley | Laboratorio: deadlock |
| 6 | 3:00 – 3:50 | 50 s | Distribución y fallos | Juan Diego y Jharley | Se apaga una instancia: `ADIOS` y reconexión |
| 7 | 3:50 – 4:45 | 55 s | Distribución y fallos | Juan Diego y Jharley | RabbitMQ apagado y las ventas siguen |
| 8 | 4:45 – 5:25 | 40 s | Estrés y rendimiento | Alexis | Gráficos, con su cámara en una esquina |
| 9 | 5:25 – 5:55 | 30 s | Repositorio y manual | Juan Diego | GitHub y la terminal con todo `healthy` |
| 10 | 5:55 – 6:25 | 30 s | Informe y cierre | Los tres | Los tres en cámara |

Lo que sigue son ideas para decir con sus palabras, **no un texto para leer**. En la columna "Acción", los
asientos son los de la toma 1 (ver §5 para las demás tomas).

### Escena 1 · Presentación (30 s)

- **En pantalla:** los tres, de frente, con las PCs en la mesa. Nombre de cada uno en un rótulo.
- **Juan Diego:** "RutaBus vende pasajes de bus. El reto es que muchos compradores quieren el mismo asiento a la
  vez, desde varias PCs, y nunca se puede vender dos veces."
- **Jharley y Alexis:** cada uno dice su nombre y qué PC maneja: servidor, cliente A y cliente B.

### Escena 2 · Arquitectura (40 s)

- **En pantalla:** `docs/diagramas/despliegue.png` (20 s) y `componentes.png` (20 s), ampliados a la parte que
  se explica.
- **Juan Diego:**
  - La PC servidor publica dos puertos: 8080 para la web y la API REST, 5000 para los sockets TCP.
  - Nginx reparte entre dos instancias iguales. PostgreSQL es la única fuente de verdad.
  - Cuando un asiento cambia, PostgreSQL avisa a las dos instancias con `LISTEN/NOTIFY`, y cada una avisa a sus
    clientes.

### Escena 3 · El aviso en vivo (35 s) — PRIMER PLANO

- **En pantalla:** PC 2 y PC 3 lado a lado. Antes de empezar, señalen arriba en cada ventana qué instancia las
  atiende; lo ideal es que sean distintas.

| Quién | Acción | Qué se debe ver |
|---|---|---|
| Jharley (A) | Elige el asiento **10** y pulsa **Apartar** | En A: amarillo con la insignia "TÚ" y la cuenta regresiva |
| Alexis (B) | **No toca nada:** manos fuera del teclado, a la vista | En B, el 10 pasa a "Apartado por otro" al instante. Abajo: `Aviso en vivo … asiento 10 → retenido` |
| Jharley (A) | Pulsa **Liberar** | En B, el 10 vuelve a blanco |

- **Jharley:** "Alexis no tocó nada. El servidor le **empuja** el cambio por su conexión TCP, aunque a cada
  uno lo atiende una instancia distinta." El retraso medido en una sola PC es de unos 0,1 a 0,3 s.

### Escena 4 · Un asiento, un solo ganador (50 s) — PRIMER PLANO

**Parte A, a mano (15 s).** PC 2 y PC 3 lado a lado.

| Quién | Acción | Qué se debe ver |
|---|---|---|
| Los dos | Eligen el asiento **11** | Azul con ✓ en las dos pantallas |
| Los dos | Cuentan "tres, dos, uno" y pulsan **Apartar** | Uno lo obtiene. El otro ve uno de estos mensajes: "Ese asiento acaba de ser apartado por otro pasajero" (los dos pedidos llegaron al servidor) o "El asiento 11 que habías elegido acaba de ser apartado…" (el aviso llegó antes que su clic) |

Los dos resultados son correctos. Casi siempre gana el aviso, porque llega en una fracción de segundo.

**Parte B, 100 a la vez (20 s).** Terminal de la PC 1 a pantalla completa y con letra grande:

```powershell
.\bus-reservas\PRUEBA_CONCURRENCIA.bat http://127.0.0.1:8080 LIM-ICA-01 20
```

Acerquen la imagen a estas líneas:

```
Retenciones creadas (201): 1
Conflictos (409): 99
Atendidas por instancia: {reservas-1=50, reservas-2=50}
RESULTADO: una retencion y ninguna duplicada en esta prueba.
```

Detalle que conviene mostrar: si un cliente está mirando ese viaje, su asiento 20 se pone amarillo cerca de un
segundo y vuelve a blanco, porque la prueba libera su asiento al terminar.

**Parte C, el porqué (15 s).** `InventarioPostgres.java`, línea del `FOR UPDATE`, y el índice
`reserva_activa_por_asiento` en `V1__inventario.sql`.

- **Alexis:** "Cien pedidos al mismo asiento, repartidos entre las dos instancias. Uno gana y 99 reciben
  conflicto. Un lock de Java no bastaría, porque cada instancia tendría el suyo; por eso el lock lo guarda
  PostgreSQL con `SELECT … FOR UPDATE`, y un índice único es la segunda defensa."

### Escena 5 · Laboratorio (25 s)

- **En pantalla:** `http://127.0.0.1:8080/laboratorio.html`, tarjeta "Deadlock y solución", botón "Detectar y
  corregir".
- **Jharley:** "Dos hilos se esperan mutuamente y la JVM detecta el ciclo. Se corrige pidiendo los locks siempre
  en el mismo orden."

### Escena 6 · Se apaga una instancia (50 s) — PRIMER PLANO

- **En pantalla:** la PC 1 con dos terminales, y la PC 2 (cliente A).

**Antes de grabar,** en la terminal 1 de la PC 1:

```powershell
.\scripts\probar-sockets.ps1 -Pedidos '{"comando":"HOLA"}' -Escuchar LIM-ICA-01 -Segundos 300
```

La respuesta de `HOLA` dice qué instancia atiende a esa terminal (`"instancia":"reservas-2"`, por ejemplo). La
barra de cada cliente dice cuál lo atiende a él. Para que el `ADIOS` y la reconexión salgan en la misma toma, la
terminal y el cliente A deben estar en la **misma** instancia. Si no coinciden, cierra la terminal con Ctrl+C y
ejecuta el comando otra vez: cada conexión nueva le toca a la otra.

| Quién | Acción | Qué se debe ver |
|---|---|---|
| Jharley (A) | Aparta el asiento **12** | "Apartado por ti" y la cuenta regresiva |
| Juan Diego | Terminal 2: `docker compose stop reservas-2` (la instancia de A) | Terminal 1, en amarillo: `<< {"tipo":"ADIOS","motivo":"el servidor se esta apagando; vuelve a conectarte"}` |
| Nadie | Esperar | En A: **"Reconectando…"** en rojo y, cerca de 1 s después, "Conectado · te atiende reservas-1" |
| Jharley (A) | Pulsa **Confirmar y pagar** | Comprobante: la reserva sobrevivió a la caída |

- **Juan Diego:** "Apago una de las dos instancias con clientes conectados. Antes de irse, se despide con
  `ADIOS`."
- **Jharley:** "Mi cliente se reconectó solo a la otra instancia y mi asiento sigue apartado, porque la reserva
  vive en PostgreSQL, no en la instancia que cayó."
- **Ojo con el tiempo:** el asiento se confirma dentro de los **120 s** desde que se apartó.

**Al terminar la toma:** `docker compose up -d --wait` (la instancia tarda unos 35 s en estar sana).
Los dos clientes quedan en la misma instancia: cierra y abre uno si vas a repetir las escenas 3 o 6.

### Escena 7 · RabbitMQ apagado (55 s) — PRIMER PLANO

- **En pantalla:** terminal de la PC 1 y cliente A.

| Quién | Acción | Qué se debe ver |
|---|---|---|
| Juan Diego | `docker compose stop rabbitmq` | `rabbitmq` detenido |
| Jharley (A) | Aparta el asiento **13** y confirma | "¡Reserva confirmada!" y el comprobante: **la venta sigue** |
| Juan Diego | Consulta de pendientes (abajo) | `pendientes: 1` (o más): el evento espera en el outbox |
| Juan Diego | `docker compose start rabbitmq` | — |
| *(corte)* | Esperar cerca de 1 minuto sin cortar la grabación; se recorta al editar | — |
| Juan Diego | Repite la consulta y mira el registro del worker | `pendientes: 0` y `NOTIFICACION SIMULADA para …, asiento 13` |

```powershell
docker compose exec postgres psql -U rutabus -d rutabus -c "SELECT count(*) AS pendientes FROM evento_outbox WHERE publicado_en IS NULL"
```

```powershell
docker compose logs --tail 200 --no-log-prefix notificaciones-worker | Select-String "NOTIFICACION SIMULADA"
```

- **Jharley:** "El sistema de mensajes está apagado y yo compro igual."
- **Juan Diego:** "La venta y su evento se guardan en la misma transacción: es el patrón outbox. Al volver
  RabbitMQ, el evento sale solo y la notificación llega una sola vez."

### Escena 8 · Rendimiento (40 s)

- **En pantalla:** `docs/informe/figuras/fig3-throughput.png` y `fig5-confirmaciones.png`.
- **Alexis:**
  - Se midió con 1, 10, 50 y 100 usuarios, 3 repeticiones, con 1 y con 2 instancias.
  - Con pagos, dos instancias confirman el doble: de 7.2 a 14.8 por segundo.
  - Sin contención solo mejora cerca de 1.2 veces, porque el límite pasa a ser PostgreSQL.
  - Cero errores y cero duplicados en 42 corridas.

### Escena 9 · Repositorio y manual (30 s)

- **En pantalla:** GitHub (README y `docs/DESPLIEGUE.md`) y luego la terminal con `docker compose ps`, todo
  `healthy`.
- **Juan Diego:** "Con Docker, cualquiera lo levanta con un comando. Hay 114 pruebas automáticas; las de
  integración usan PostgreSQL y RabbitMQ reales."

### Escena 10 · Informe y cierre (30 s)

- **En pantalla:** los tres en cámara; de fondo o en un corte, la portada del informe.
- Cada uno dice **una** idea: qué aprendió o qué límite tiene el sistema (una sola copia de PostgreSQL, sin TLS ni
  inicio de sesión, pagos simulados). El detalle está en el informe.

## 3. Preparación

### 3.1 Unos días antes

- [ ] Confirmar con el profesor la duración, la visibilidad en YouTube (pública u oculta) y la fecha de entrega.
- [ ] PC 1: `docker compose build`.
- [ ] PC 1: `.\cliente-escritorio\COMPILAR-CLIENTE.bat`, y copiar al USB
      `cliente-escritorio\ejecutable\rutabus-cliente-0.5.0.jar` y `cliente-escritorio\INICIAR-CLIENTE.bat`.
- [ ] PC 2 y PC 3: copiar los dos archivos a una misma carpeta. Comprobar `java -version` (17 o superior).
- [ ] **Ensayar en el lugar y con la red de la grabación.** Si es el Wi-Fi de la universidad, llevar listo el
      hotspot.
- [ ] Grabar 10 segundos de prueba en cada PC y **revisar la imagen y el audio**.
- [ ] Para la escena 9, la versión 0.5.0 debe estar ya en la rama `main` de GitHub.

### 3.2 PC 1, servidor (30 min antes)

- [ ] Detener otras aplicaciones pesadas: Docker y OBS comparten la memoria.
- [ ] En `.env`: `HTTP_ESCUCHA=0.0.0.0`. Hacerlo **antes de grabar**: ese archivo tiene las claves.
- [ ] Renovar el catálogo, para que las salidas tengan fechas próximas (7 días desde mañana):

  > **Esto borra las reservas, opiniones y notificaciones guardadas** en el Docker de RutaBus de esta PC.

  ```powershell
  docker compose down -v
  ```
- [ ] Levantar todo (unos 2 minutos):

  ```powershell
  docker compose up -d --wait
  ```
- [ ] Abrir la red y **anotar la IP**: `____________________`

  ```powershell
  .\scripts\abrir-red-local.ps1
  ```
- [ ] Ejecutar `PRUEBA_CONCURRENCIA.bat` una vez sin grabar. La primera vez después de arrancar es más lenta
      (unos 6 s); las siguientes bajan a 2 s o menos.
- [ ] Letra de la terminal en 16 pt o más. Abrir en pestañas los diagramas, los gráficos, el laboratorio y GitHub.

### 3.3 PC 2 y PC 3, clientes

- [ ] Conectarse a la **misma red** que la PC 1.
- [ ] `.\INICIAR-CLIENTE.bat <IP del servidor>` y pulsar **Probar conexión**: deben salir dos ✔ (8080 y 5000).
- [ ] Conectar y elegir el mismo viaje: el **primero de la lista** (Lima → Ica, 09:00, BrisaRuta). Es `LIM-ICA-01`,
      el que usan los comandos.
- [ ] Comprobar que la barra de cada cliente diga una instancia distinta. Si coinciden, cerrar y abrir uno.
- [ ] Nombres de pasajero de ejemplo (Ana, Beto), no datos reales.
- [ ] Opcional: abrir `http://<IP del servidor>:8080` en un celular y mostrarlo unos segundos en la escena 3. El
      portal también cambia solo, pero **pregunta cada 2 s**; al cliente de escritorio el servidor le avisa al
      instante. Es una buena forma de explicar REST frente a sockets.

### 3.4 Las tres PCs

- [ ] Notificaciones de Windows en **No molestar**. Cerrar correo, chats y pestañas personales.
- [ ] Conectadas a la corriente y sin suspensión de pantalla.
- [ ] Misma resolución (1920×1080) y misma escala (100 % o 125 %).

## 4. Cómo grabar las dos PCs a la vez

**Recomendado: OBS en cada PC y, además, el celular grabando ambas pantallas.** OBS da la imagen nítida; el celular
prueba, en un solo plano sin cortes, que son dos PCs distintas y que el cambio es inmediato. Si algo falla con
OBS, la toma del celular sirve sola.

### 4.1 OBS en cada PC

- [ ] **Fuente:** "Captura de pantalla" completa. "Captura de ventana" a veces sale en negro con programas Java.
- [ ] **Ajustes → Video:** 1920×1080 y 30 FPS en las tres PCs.
- [ ] **Ajustes → Salida:** formato **MKV**, que no se pierde si la PC se apaga. Luego: Archivo → Convertir
      grabaciones, a MP4.
- [ ] **Codificador** por hardware (NVENC, QuickSync o AMD) si aparece: deja libre el procesador, sobre todo en la PC 1.
- [ ] **Cámara:** agregar "Dispositivo de captura de video" en una esquina que no tape los asientos ni la barra de
      conexión.
- [ ] **Audio:** grabar el micrófono en las tres PCs, aunque solo se use uno; sirve para sincronizar.

### 4.2 El celular

- [ ] Horizontal, en trípode, con las dos pantallas completas en el cuadro y sin reflejos.
- [ ] 1080p a 30 FPS, con el enfoque y la exposición bloqueados (mantener pulsada la pantalla). Si la pantalla
      parpadea en el video, subir el brillo del monitor.
- [ ] Que se vean también las manos: en la escena 3 demuestran que nadie toca la PC 3.

### 4.3 Sincronizar y unir

1. Todos empiezan a grabar. Una persona dice "escena 3, toma 1" y da **una palmada** que se oiga en todos los
   micrófonos.
2. En el editor (DaVinci Resolve, Shotcut, CapCut o similar), poner cada grabación en una pista y alinear el
   **pico de la palmada** en el audio.
3. Dejar el audio del mejor micrófono y silenciar los demás.
4. Pantalla dividida: cada PC al 50 % del ancho. Para que se lea, **recortar cada una al mapa de asientos y la
   barra inferior**, no a la ventana completa.
5. Comprobar la sincronización contra la toma del celular. **No ajusten el desfase a mano para que el aviso
   parezca más rápido:** alineen con la palmada y dejen el retraso real.

Nombre de los archivos: `escena03-toma1-pc2.mkv`. Copien todo a una sola PC el mismo día.

## 5. Tomas

### 5.1 Asientos para cada toma

Una venta confirmada no se puede deshacer, así que cada toma usa asientos nuevos del mismo viaje. El **20** queda
reservado para `PRUEBA_CONCURRENCIA`, que lo libera sola.

| Toma | Escena 3 | Escena 4 | Escena 6 | Escena 7 | Salió bien |
|---|---|---|---|---|---|
| 1 | 10 | 11 | 12 | 13 | [ ] |
| 2 | 14 | 15 | 16 | 17 | [ ] |
| 3 | 18 | 19 | 21 | 22 | [ ] |
| 4 | 23 | 24 | 25 | 26 | [ ] |

### 5.2 Qué mostrar en primer plano

| Momento | A qué acercar la imagen | Truco al editar |
|---|---|---|
| Aviso en vivo | El asiento en B y la línea `Aviso en vivo` de abajo | Repetir el instante a media velocidad, con el rótulo "repetición" |
| Un solo ganador | `201: 1`, `409: 99` y la línea `RESULTADO` | Congelar 3 s |
| `ADIOS` y reconexión | La línea amarilla de la terminal y la barra superior del cliente | "Reconectando…" dura **cerca de 1 s**: congelar el cuadro 2 s o ponerlo en cámara lenta |
| Ventas sin RabbitMQ | `rabbitmq` detenido y, al lado, "¡Reserva confirmada!" | Que las dos cosas se vean en el mismo cuadro |

### 5.3 Qué repetir si sale mal

- [ ] **Escena 3:** si alguien tocó la PC 3, si las dos ventanas miraban viajes distintos o si no se lee el asiento.
      Es la toma más importante: **grabar al menos dos buenas**.
- [ ] **Escena 4:** si sale `NO CONCLUYENTE`, el asiento 20 estaba ocupado; usen otro número libre al final del
      comando. A mano, repitan hasta que se entienda quién ganó.
- [ ] **Escena 6:** si se detuvo la instancia equivocada (A no pasó a "Reconectando…"), si la terminal no mostró el
      `ADIOS` o si la reserva venció (pasaron 120 s). Antes de repetir: `docker compose up -d --wait`.
- [ ] **Escena 7:** si no se ve `pendientes: 1` o más. Antes de repetir, RabbitMQ debe estar `healthy` y los
      pendientes en 0.
- [ ] **Cualquier escena:** notificación en pantalla, claves o datos personales a la vista, o audio malo. Revisen
      cada toma **antes** de desarmar las PCs.

No hace falta repetir por un titubeo: se corta. **Sí** es mejor repetir que hacer un corte justo en el momento de la
prueba, porque un corte ahí le quita credibilidad.

## 6. Plan B

| Si falla | Qué hacer |
|---|---|
| La red no deja conectar las PCs | Hotspot de un celular con las tres PCs conectadas. La IP cambia: repetir `abrir-red-local.ps1` |
| Falta una PC, o una no conecta | El cliente B corre en la PC 1: `.\cliente-escritorio\INICIAR-CLIENTE.bat 127.0.0.1`. Sigue habiendo dos PCs |
| Solo hay una PC | Dos ventanas del cliente lado a lado en la misma PC. Díganlo en el video: son dos procesos con dos conexiones TCP |
| OBS va lento o se cuelga en la PC 1 | Grabar esa PC con el celular, o bajar OBS a 720p |
| Docker no levanta | Modo memoria (`bus-reservas\COMPILAR.bat` y `bus-reservas\INICIAR.bat --server.address=0.0.0.0`): sirven las escenas 3 y 4; no las 6 y 7, que necesitan dos instancias y RabbitMQ |
| Una prueba de fallos no sale | `.\scripts\prueba-failover.ps1` y `.\scripts\prueba-rabbit-caido.ps1` hacen la demostración completa y terminan con un resultado |
| No hay tiempo de repetir | Evidencias guardadas en `bus-reservas/evidencias/` y `rendimiento/resultados/`, diciendo que son de una prueba anterior |

## 7. Problemas frecuentes

| Síntoma | Causa probable | Qué hacer |
|---|---|---|
| El cliente no conecta y en la PC 1 todo funciona | **Firewall** sin las reglas, o `HTTP_ESCUCHA` sigue en `127.0.0.1` | En la PC 1: `.\scripts\abrir-red-local.ps1` dice cuál de las dos falta |
| El script avisa que el perfil es **Público** | Windows trata la red como no confiable y las reglas no aplican | Si la red es suya: Configuración → Red e Internet → la red → **Red privada**. Si no, hotspot |
| Todo en `[OK]` en la PC 1, pero `Test-NetConnection <IP> -Port 5000` falla en la PC 2 | El Wi-Fi **aísla a los equipos** (típico en la universidad) | Hotspot o router propio |
| Funcionaba y dejó de conectar | **Cambió la IP** del servidor al reconectarse a la red | Repetir `abrir-red-local.ps1` y usar la IP nueva |
| `INICIAR-CLIENTE.bat` no encuentra Java, o es una versión anterior a la 17 | **Java no instalado** en esa PC | Instalar Temurin 17 desde el USB y abrir el `.bat` otra vez |
| ✔ en 8080 y ✘ en 5000 | Falta la regla del puerto 5000 | Repetir `abrir-red-local.ps1` |
| Las salidas tienen fechas pasadas | El catálogo se creó hace más de una semana | `docker compose down -v` y `up -d --wait` (borra los datos) |
| OBS graba en negro | Captura de ventana, o dos tarjetas gráficas | Usar "Captura de pantalla"; si sigue, Configuración de gráficos de Windows → OBS → ahorro de energía |

La lista completa de problemas de red está en [DESPLIEGUE.md](DESPLIEGUE.md), sección 8.4.

## 8. Al terminar

- [ ] Copiar todas las tomas a una PC y a otro disco **antes** de borrar nada.
- [ ] PC 1: `.\scripts\cerrar-red-local.ps1`.
- [ ] PC 1: en `.env`, volver a `HTTP_ESCUCHA=127.0.0.1` y ejecutar `docker compose up -d --wait`.
- [ ] Si se cambió una red ajena a Privada, volver a ponerla en Pública.

**Antes de publicar**

- [ ] Ver el video completo una vez: que no aparezcan claves, el archivo `.env`, correos, chats ni datos personales.
- [ ] Los tres aparecen y hablan. Se leen los textos a 1080p, también desde un celular.
- [ ] Si se usa música, que sea libre de derechos y no tape las voces.
- [ ] Subirlo a YouTube con el título, los nombres y el curso. Esperar a que termine de procesar en HD.
- [ ] Abrir el enlace en una ventana de incógnito, para comprobar que otra persona puede verlo.
- [ ] Pegar el enlace en el [README](../README.md) y en la ficha del informe.

## 9. Registro del ensayo

Tiempos medidos el 12 de diciembre de 2026 en **una sola PC** con dos ventanas reales del cliente. Completen la
última columna con su ensayo en red.

| Qué | Medido en una PC | En red (completar) |
|---|---|---|
| Aviso en vivo: del clic de A al cambio en B | 85 – 320 ms | |
| `PRUEBA_CONCURRENCIA`: 1 ganador, 99 conflictos | Sí, 50/50 entre instancias | |
| De `docker compose stop` a "Reconectando…" | 1 s | |
| De "Reconectando…" a "Conectado" en la otra instancia | 1,1 s | |
| La reserva apartada se confirma después de la caída | Sí | |
| Instancia sana otra vez | 34 s | |
| Venta con RabbitMQ apagado | Confirmada; 1 evento pendiente | |
| De `start rabbitmq` a la notificación del worker | 57 s | |
