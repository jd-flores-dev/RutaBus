-- notificaciones-worker: base propia, separada de la base de reservas.

-- Idempotencia: cada evento_id se registra UNA vez (clave primaria). RabbitMQ entrega
-- "al menos una vez"; si un evento llega repetido, solo aumenta "entregas" y no se
-- vuelve a notificar. Resultado: efecto unico, aunque la entrega no lo sea.
CREATE TABLE evento_procesado (
    evento_id     uuid        PRIMARY KEY,
    tipo          varchar(40) NOT NULL,
    entregas      integer     NOT NULL DEFAULT 1,
    procesado_en  timestamptz NOT NULL DEFAULT clock_timestamp(),
    ultima_en     timestamptz NOT NULL DEFAULT clock_timestamp()
);

-- La notificacion es simulada: se guarda aqui y se escribe en el log; no se envian correos.
CREATE TABLE notificacion (
    id            uuid        PRIMARY KEY,
    evento_id     uuid        NOT NULL UNIQUE REFERENCES evento_procesado (evento_id),
    reserva_id    uuid        NOT NULL,
    destinatario  varchar(60) NOT NULL,
    canal         varchar(20) NOT NULL DEFAULT 'SIMULADO',
    mensaje       text        NOT NULL,
    creada_en     timestamptz NOT NULL DEFAULT clock_timestamp()
);
