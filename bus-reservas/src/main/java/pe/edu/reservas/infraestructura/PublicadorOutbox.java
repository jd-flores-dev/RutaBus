package pe.edu.reservas.infraestructura;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Envia a RabbitMQ los eventos pendientes del outbox. Corre en todas las instancias.
 *
 * - FOR UPDATE SKIP LOCKED: dos publicadores nunca toman la misma fila a la vez; cada uno
 *   salta las que el otro ya tiene y sigue con las demas.
 * - Un evento se marca publicado SOLO si el broker confirmo (ack) y ninguna cola lo devolvio.
 *   Si RabbitMQ esta caido, los eventos quedan pendientes y se reintentan en el siguiente ciclo:
 *   vender no depende de RabbitMQ.
 * - Garantia: "al menos una vez". Si la instancia cae entre el ack y el commit, el evento se
 *   reenvia; el worker lo reconoce por su id (messageId) y no repite el efecto.
 */
public final class PublicadorOutbox {
    private static final Logger LOG = LoggerFactory.getLogger(PublicadorOutbox.class);
    static final int LOTE = 100;
    private static final long ESPERA_CONFIRMACION_MS = 5000;

    record Pendiente(UUID id, String tipo, String payload) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaccion;
    private final RabbitTemplate rabbit;
    private final String instancia;
    private volatile boolean brokerDisponible = true;

    public PublicadorOutbox(JdbcTemplate jdbc, PlatformTransactionManager transacciones, RabbitTemplate rabbit,
                            String instancia) {
        this.jdbc = jdbc;
        this.transaccion = new TransactionTemplate(transacciones);
        this.transaccion.setTimeout(30);
        this.rabbit = rabbit;
        this.instancia = instancia;
    }

    @Scheduled(fixedDelayString = "${reservas.publicador.intervalo-ms:1000}")
    public void ejecutar() {
        try {
            // Si el lote salio completo, puede haber mas: se sigue sin esperar al siguiente ciclo.
            int vueltas = 0;
            while (publicarPendientes() == LOTE && ++vueltas < 20) { }
        } catch (DataAccessException | TransactionException e) {
            LOG.warn("Publicador: la base no respondio, se reintenta en el siguiente ciclo: {}",
                e.getMostSpecificCause().getMessage());
        }
    }

    /** Publica un lote de pendientes. Devuelve cuantos quedaron marcados como publicados. */
    public int publicarPendientes() {
        Integer publicados = transaccion.execute(estado -> {
            List<Pendiente> lote = jdbc.query("""
                SELECT id, tipo, payload::text FROM evento_outbox
                WHERE publicado_en IS NULL
                ORDER BY creado_en
                LIMIT ?
                FOR UPDATE SKIP LOCKED""",
                (rs, n) -> new Pendiente(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)), LOTE);
            if (lote.isEmpty()) return 0;

            // 1) Enviar todo el lote; las confirmaciones del broker llegan en paralelo.
            Map<UUID, CorrelationData> enviados = new LinkedHashMap<>();
            String errorDeEnvio = null;
            for (Pendiente p : lote) {
                CorrelationData correlacion = new CorrelationData(p.id().toString());
                try {
                    rabbit.send(ConfigRabbit.EXCHANGE, ruta(p.tipo()), mensaje(p), correlacion);
                    enviados.put(p.id(), correlacion);
                } catch (AmqpException e) {
                    errorDeEnvio = "RabbitMQ no disponible: " + causa(e);
                    break; // Sin conexion no tiene sentido intentar el resto del lote.
                }
            }
            // 2) Marcar cada evento segun su confirmacion. Todo en la misma transaccion del SELECT.
            int ok = 0;
            for (Pendiente p : lote) {
                CorrelationData correlacion = enviados.get(p.id());
                String fallo = correlacion == null ? Objects.requireNonNullElse(errorDeEnvio, "No enviado")
                    : esperarConfirmacion(correlacion);
                if (fallo == null) {
                    jdbc.update("""
                        UPDATE evento_outbox
                        SET publicado_en = clock_timestamp(), intentos = intentos + 1, ultimo_error = NULL
                        WHERE id = ?""", p.id());
                    ok++;
                } else {
                    jdbc.update("UPDATE evento_outbox SET intentos = intentos + 1, ultimo_error = left(?, 500) WHERE id = ?",
                        fallo, p.id());
                }
            }
            informar(ok, lote.size(), errorDeEnvio);
            return ok;
        });
        return publicados == null ? 0 : publicados;
    }

    /** null si el broker confirmo y alguna cola recibio el mensaje; si no, el motivo. */
    private String esperarConfirmacion(CorrelationData correlacion) {
        try {
            CorrelationData.Confirm confirmacion = correlacion.getFuture().get(ESPERA_CONFIRMACION_MS, TimeUnit.MILLISECONDS);
            if (correlacion.getReturned() != null) {
                return "Ninguna cola recibio el mensaje (devuelto): " + correlacion.getReturned().getReplyText();
            }
            if (!confirmacion.isAck()) return "El broker rechazo el mensaje: " + confirmacion.getReason();
            return null;
        } catch (TimeoutException e) {
            return "Sin confirmacion del broker en " + ESPERA_CONFIRMACION_MS + " ms";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Publicacion interrumpida";
        } catch (ExecutionException e) {
            return "Error al confirmar: " + causa(e);
        }
    }

    private Message mensaje(Pendiente p) {
        MessageProperties propiedades = new MessageProperties();
        propiedades.setMessageId(p.id().toString());  // evento_id: clave de idempotencia del worker
        propiedades.setType(p.tipo());
        propiedades.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        propiedades.setContentEncoding(StandardCharsets.UTF_8.name());
        propiedades.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        propiedades.setAppId("bus-reservas");
        propiedades.setHeader("instancia", instancia);
        propiedades.setTimestamp(new Date());
        return new Message(p.payload().getBytes(StandardCharsets.UTF_8), propiedades);
    }

    private static String ruta(String tipo) {
        return switch (tipo) {
            case "ReservaConfirmada" -> ConfigRabbit.RUTA_CONFIRMADA;
            // Sin cola enlazada: el mensaje vuelve y el evento queda pendiente, visible en ultimo_error.
            default -> "evento.desconocido";
        };
    }

    private static String causa(Throwable e) {
        Throwable raiz = e;
        while (raiz.getCause() != null && raiz.getCause() != raiz) raiz = raiz.getCause();
        return raiz.getClass().getSimpleName() + (raiz.getMessage() == null ? "" : ": " + raiz.getMessage());
    }

    /** Registra solo los cambios de estado del broker, no un aviso por segundo mientras este caido. */
    private void informar(int publicados, int total, String errorDeEnvio) {
        boolean disponible = errorDeEnvio == null;
        if (disponible != brokerDisponible) {
            brokerDisponible = disponible;
            if (disponible) LOG.info("Publicador: RabbitMQ disponible de nuevo; se envian los eventos pendientes.");
            else LOG.warn("Publicador: {}. Los eventos quedan pendientes en el outbox.", errorDeEnvio);
        }
        if (publicados > 0) LOG.info("Publicador: {} de {} eventos publicados.", publicados, total);
    }
}
