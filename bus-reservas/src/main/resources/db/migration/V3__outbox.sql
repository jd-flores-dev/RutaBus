-- RutaBus v0.4.0: patron outbox.
-- Guardar la venta (PostgreSQL) y avisar a RabbitMQ son dos sistemas: si se hiciera en dos
-- pasos, una caida entre ambos dejaria una venta sin aviso o un aviso sin venta. Por eso la
-- confirmacion y su evento "pendiente" se guardan en LA MISMA transaccion; un publicador
-- (Etapa 8) los envia despues y marca publicado_en.

CREATE TABLE evento_outbox (
    id            uuid        PRIMARY KEY,           -- evento_id: el worker lo usa para no repetir efectos
    tipo          varchar(40) NOT NULL,
    agregado_id   uuid        NOT NULL,              -- la reserva a la que se refiere
    payload       jsonb       NOT NULL,
    creado_en     timestamptz NOT NULL DEFAULT clock_timestamp(),
    publicado_en  timestamptz,                       -- NULL = pendiente de enviar
    intentos      integer     NOT NULL DEFAULT 0,
    ultimo_error  text,
    -- Una confirmacion produce un solo evento, aunque se reintente confirmar.
    CONSTRAINT un_evento_por_agregado UNIQUE (tipo, agregado_id)
);

-- El publicador solo recorre los pendientes, en orden de creacion.
CREATE INDEX evento_outbox_pendiente ON evento_outbox (creado_en) WHERE publicado_en IS NULL;
