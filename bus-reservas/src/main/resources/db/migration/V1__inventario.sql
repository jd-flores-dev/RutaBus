-- RutaBus v0.4.0: inventario compartido por todas las instancias.
-- PostgreSQL es la unica fuente de verdad; ninguna JVM guarda asientos en RAM.

-- Una sola fila: la fecha "hoy" de la primera carga. Todas las instancias
-- generan el mismo catalogo a partir de ella (hallazgo 3: sin depender del
-- dia en que arranca cada JVM).
CREATE TABLE catalogo (
    unico       boolean     PRIMARY KEY DEFAULT true CHECK (unico),
    fecha_base  date        NOT NULL,
    cargado_en  timestamptz NOT NULL DEFAULT clock_timestamp()
);

-- Datos esenciales de cada salida. Comodidades y recorrido se derivan en Java
-- de forma determinista (CatalogoViajes) a partir de fecha_base.
CREATE TABLE viaje (
    id          varchar(40)  PRIMARY KEY,
    empresa_id  varchar(20)  NOT NULL,
    destino     varchar(40)  NOT NULL,
    fecha       date         NOT NULL,
    salida      time         NOT NULL,
    precio      numeric(8,2) NOT NULL CHECK (precio > 0),
    capacidad   smallint     NOT NULL CHECK (capacidad > 0)
);

-- Una fila por asiento. Es la fila que se bloquea con SELECT ... FOR UPDATE:
-- el mismo papel que el ReentrantLock por asiento de InventarioEnMemoria,
-- pero respetado por todas las instancias.
CREATE TABLE asiento (
    viaje_id  varchar(40) NOT NULL REFERENCES viaje (id),
    numero    smallint    NOT NULL CHECK (numero > 0),
    PRIMARY KEY (viaje_id, numero)
);

CREATE TABLE reserva (
    id              uuid        PRIMARY KEY,
    viaje_id        varchar(40) NOT NULL,
    asiento         smallint    NOT NULL,
    cliente         varchar(60) NOT NULL CHECK (length(btrim(cliente)) BETWEEN 1 AND 60),
    estado          varchar(10) NOT NULL
                    CHECK (estado IN ('RETENIDA', 'CONFIRMADA', 'CANCELADA', 'EXPIRADA')),
    creada_en       timestamptz NOT NULL,
    vence_en        timestamptz NOT NULL CHECK (vence_en > creada_en),
    actualizada_en  timestamptz NOT NULL,
    FOREIGN KEY (viaje_id, asiento) REFERENCES asiento (viaje_id, numero)
);

-- Segunda defensa: aunque hubiera un error en Java, la base rechaza dos
-- reservas activas para el mismo asiento.
CREATE UNIQUE INDEX reserva_activa_por_asiento
    ON reserva (viaje_id, asiento)
    WHERE estado IN ('RETENIDA', 'CONFIRMADA');

-- El expirador busca solo retenciones vencidas, sin recorrer 18,144 asientos (hallazgo 9).
CREATE INDEX reserva_retenida_por_vencimiento
    ON reserva (vence_en)
    WHERE estado = 'RETENIDA';
