-- RutaBus v0.4.0: opiniones compartidas por todas las instancias (hallazgo 2).
-- Antes vivian en la RAM de cada JVM: una opinion aparecia o desaparecia segun
-- la instancia que respondiera.

CREATE TABLE opinion (
    id          uuid         PRIMARY KEY,
    empresa_id  varchar(20)  NOT NULL,
    -- Identificador del navegador; no autentica personas.
    cliente_id  uuid         NOT NULL,
    autor       varchar(60)  NOT NULL CHECK (length(btrim(autor)) BETWEEN 1 AND 60),
    estrellas   smallint     NOT NULL CHECK (estrellas BETWEEN 1 AND 5),
    comentario  varchar(400) NOT NULL,
    fecha       timestamptz  NOT NULL,
    -- Una opinion por navegador y empresa: editar reemplaza, nunca duplica el voto.
    -- Es el equivalente del lock por empresa de OpinionesEnMemoria, para todas las JVM.
    CONSTRAINT una_opinion_por_navegador UNIQUE (empresa_id, cliente_id)
);
