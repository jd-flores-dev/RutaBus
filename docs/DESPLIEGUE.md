# Manual de despliegue — RutaBus 0.4.0

Este manual levanta el sistema completo en una PC con Docker:

| Contenedor | Qué hace | Memoria · CPU |
|---|---|---|
| `nginx` | Entrada web en el puerto 8080; reparte entre las dos instancias | 64 MB · 0.5 |
| `reservas-1`, `reservas-2` | Servicio de reservas (Spring Boot), perfil `postgres` | 512 MB · 1 cada una |
| `postgres` | Base `rutabus` (reservas) y base `notificaciones` (worker) | 512 MB · 1 |
| `rabbitmq` | Broker de mensajes, con consola web | 400 MB · 0.5 |
| `notificaciones-worker` | Consume las ventas confirmadas y registra la notificación | 384 MB · 0.5 |

En total son unos 2.8 GB. Los límites están en `docker-compose.yml`.

![Diagrama de despliegue](diagramas/despliegue.png)

## 1. Requisitos

| Requisito | Detalle |
|---|---|
| Sistema | Windows 10/11 con WSL2, Linux o macOS |
| Docker | Docker Desktop 4.x (Windows/macOS) o Docker Engine con Compose v2 (`docker compose version`) |
| Memoria | 8 GB de RAM en la PC; al menos 4 GB asignados a Docker |
| Puertos libres | 8080 (web), 15672 (consola de RabbitMQ) y 5432 (PostgreSQL), todos solo en `127.0.0.1` |
| Internet | Solo la primera vez: imágenes de Docker y dependencias de Maven |
| Opcional | JDK 17+ (pruebas y modo sin Docker), Python 3 (gráficos), Git |

**Windows: memoria de WSL2 (recomendado).** Crea `C:\Users\<tu usuario>\.wslconfig` con:

```ini
[wsl2]
memory=4GB
swap=2GB
```

Después ejecuta `wsl --shutdown` y vuelve a abrir Docker Desktop.

## 2. Configuración

```powershell
git clone https://github.com/jd-flores-dev/RutaBus.git RutaBus
cd RutaBus
copy .env.example .env
notepad .env
```

En `.env` cambia las tres claves (`DB_PASSWORD`, `NOTIF_DB_PASSWORD` y `RABBIT_PASSWORD`).
Son solo para tu PC, y `.env` no se sube a git. Las demás variables tienen valores por defecto:

| Variable | Por defecto | Para qué |
|---|---|---|
| `HTTP_ESCUCHA` | `127.0.0.1` | `0.0.0.0` permite entrar desde otras PCs de la red local |
| `HTTP_PUERTO` | `8080` | Puerto de la web en tu PC |
| `NGINX_CONF` | `dos-instancias` | `una-instancia` deja solo `reservas-1` detrás de Nginx (comparación de rendimiento) |
| `DB_PUERTO_HOST`, `RABBIT_PUERTO_GESTION` | `5432`, `15672` | Cámbialos si esos puertos están ocupados |

## 3. Construir y levantar

```powershell
docker compose build
docker compose up -d --wait
```

- `build` compila los dos servicios Java **dentro de Docker** (no hace falta un JDK). La primera
  vez descarga dependencias y tarda unos minutos; después, unos 20 segundos.
- `up --wait` termina cuando todos los contenedores están `healthy` (unos 40 segundos).

Al arrancar sobre una base vacía, PostgreSQL crea la base del worker
(`despliegue/postgres/01-bases.sh`), Flyway aplica las migraciones una sola vez aunque arranquen
las dos instancias a la vez, y se cargan 504 viajes con 18,144 asientos.

## 4. Verificar

```powershell
docker compose ps                                    # todo "healthy"
1..4 | ForEach-Object { (Invoke-RestMethod http://127.0.0.1:8080/hola).instancia }   # alterna reservas-1 / reservas-2
.\scripts\prueba-e2e.ps1                             # recorrido completo con consultas de control
```

Después abre http://127.0.0.1:8080 en el navegador, reserva un asiento y confírmalo.
La notificación simulada aparece en el log del worker:

```powershell
docker compose logs -f notificaciones-worker
```

## 5. Operación diaria

| Acción | Comando |
|---|---|
| Ver logs de un servicio | `docker compose logs -f reservas-1` |
| Ver uso de memoria y CPU | `docker stats` |
| Detener sin borrar datos | `docker compose down` |
| Volver a levantar | `docker compose up -d --wait` |
| Actualizar a una versión nueva del código | `git pull`, `docker compose build`, `docker compose up -d --wait` |
| **Borrar todos los datos** y renovar el catálogo | `docker compose down -v` (no se puede deshacer) |
| Consultar la base de reservas | `docker compose exec postgres psql -U rutabus -d rutabus` |
| Ver las colas | `docker compose exec rabbitmq rabbitmqctl list_queues name messages consumers` |

## 6. Pruebas de tolerancia a fallos

Con el sistema levantado:

```powershell
.\scripts\prueba-failover.ps1                # reservas-1 se detiene bajo carga (docker stop)
.\scripts\prueba-failover.ps1 -Modo kill     # caída abrupta (docker kill)
.\scripts\prueba-rabbit-caido.ps1            # se vende con RabbitMQ detenido
docker compose stop notificaciones-worker    # se vende con el worker detenido...
docker compose start notificaciones-worker   # ...y al volver procesa lo acumulado
```

## 7. Solución de problemas

| Síntoma | Causa probable | Qué hacer |
|---|---|---|
| `Define DB_PASSWORD en .env` | Falta `.env` o una clave | `copy .env.example .env` y completa las claves |
| `port is already allocated` | 8080, 5432 o 15672 ocupado (por ejemplo, `INICIAR.bat` abierto) | Cierra el otro programa o cambia `HTTP_PUERTO`, `DB_PUERTO_HOST` o `RABBIT_PUERTO_GESTION` |
| Un contenedor queda `unhealthy` | Falta memoria o arranque lento | `docker compose logs <servicio>`; revisa la memoria de WSL (sección 1) y repite `up -d --wait` |
| El worker se reinicia en bucle con un error de autenticación o `database "notificaciones" does not exist` | El volumen de PostgreSQL se creó antes de la Etapa 9, o cambiaste `NOTIF_DB_PASSWORD` | `docker compose exec postgres sh /docker-entrypoint-initdb.d/01-bases.sh` (idempotente, no borra datos) |
| Una segunda copia del proyecto (otra carpeta) reemplaza los contenedores de la primera o muestra sus mismos datos | `docker-compose.yml` fija el nombre de proyecto `rutabus`: todas las copias usan los mismos contenedores y volúmenes (`rutabus_datos-postgres`, `rutabus_datos-rabbitmq`) | En la segunda copia usa otro nombre de proyecto en todos los comandos: `docker compose -p rutabus-prueba up -d --wait` (y el mismo `-p` en `ps`, `logs` y `down`). Los scripts de `scripts\` no usan `-p`: en esa terminal define antes `$env:COMPOSE_PROJECT_NAME = "rutabus-prueba"`. Si las dos copias corren a la vez, cambia también `HTTP_PUERTO`, `DB_PUERTO_HOST` y `RABBIT_PUERTO_GESTION` en el `.env` de la segunda |
| `password authentication failed for user …` en reservas o en el worker, o `ACCESS_REFUSED` de RabbitMQ, después de editar `.env` | PostgreSQL y RabbitMQ guardan las claves solo en el primer arranque de su volumen: cambiar `DB_PASSWORD`, `NOTIF_DB_PASSWORD` o `RABBIT_PASSWORD` después no las actualiza | `docker compose down -v` (**borra todos los datos**: reservas, notificaciones y colas; en este proyecto son datos de prueba) y luego `docker compose up -d --wait`. Si quieres conservar los datos, vuelve a poner en `.env` las claves anteriores |
| `Unable to establish loopback connection` al ejecutar Java en Windows | La carpeta temporal del usuario tiene espacios | Ya está resuelto en `mvnw.cmd` y en los `.bat`; a mano, usa `java "-Djdk.net.unixdomain.tmpdir=$env:PUBLIC" …` |
| `sh: ./mvnw: not found` o `\r` al construir | `mvnw` con fin de línea CRLF | Clona otra vez con git (`.gitattributes` lo deja en LF) |
| La web responde 503 `BD_NO_DISPONIBLE` | PostgreSQL detenido o sin conexiones libres | `docker compose ps postgres`; la app se recupera sola cuando la base vuelve |
| Los eventos quedan pendientes en el outbox | RabbitMQ detenido | `docker compose start rabbitmq`; salen solos en segundos |

## 8. Acceso desde otra PC de la red local

1. En `.env`: `HTTP_ESCUCHA=0.0.0.0`, y luego `docker compose up -d --wait`.
2. Busca la IPv4 de la PC con `ipconfig`.
3. Desde la otra PC, abre `http://<IPv4>:8080/hola`.
4. Si el firewall de Windows lo bloquea, permite el puerto 8080 solo en redes privadas.
   La base de datos y RabbitMQ siguen sin exponerse a la red.
