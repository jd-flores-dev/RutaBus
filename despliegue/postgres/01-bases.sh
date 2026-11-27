#!/bin/sh
# RutaBus - base y usuario propios del worker de notificaciones.
#
# PostgreSQL ejecuta este script solo al crear un volumen vacio (docker-entrypoint-initdb.d).
# Es idempotente: sobre una base existente se puede ejecutar a mano sin borrar nada:
#   docker compose exec postgres sh /docker-entrypoint-initdb.d/01-bases.sh
set -eu
: "${NOTIF_DB_PASSWORD:?Falta NOTIF_DB_PASSWORD (ver .env.example)}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" -v clave="$NOTIF_DB_PASSWORD" <<'SQL'
-- Usuario del worker: se crea si no existe y su clave se sincroniza con .env.
SELECT format('CREATE ROLE notificaciones LOGIN PASSWORD %L', :'clave')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'notificaciones')\gexec
SELECT format('ALTER ROLE notificaciones PASSWORD %L', :'clave')\gexec

SELECT 'CREATE DATABASE notificaciones OWNER notificaciones'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'notificaciones')\gexec

-- Cada servicio es dueno de sus datos: el worker no puede entrar a la base de reservas.
REVOKE CONNECT ON DATABASE rutabus FROM PUBLIC;
REVOKE CONNECT ON DATABASE notificaciones FROM PUBLIC;
GRANT CONNECT ON DATABASE notificaciones TO notificaciones;
SQL
echo "Base 'notificaciones' lista."
