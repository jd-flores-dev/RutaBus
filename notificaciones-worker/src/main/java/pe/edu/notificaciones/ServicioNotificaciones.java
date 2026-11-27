package pe.edu.notificaciones;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Efecto unico con entrega "al menos una vez".
 *
 * En UNA transaccion: registrar evento_id (clave primaria) y, solo si es nuevo, crear la
 * notificacion. Si el mismo evento llega otra vez (reenvio del publicador, o el worker cayo
 * entre el commit y el ack), el INSERT choca con la clave, solo suma una entrega y no notifica.
 * Dos entregas simultaneas del mismo evento tambien terminan en una sola notificacion:
 * PostgreSQL hace esperar a la segunda hasta que la primera confirme.
 */
@Service
public class ServicioNotificaciones {
    private static final Logger LOG = LoggerFactory.getLogger(ServicioNotificaciones.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaccion;

    public ServicioNotificaciones(JdbcTemplate jdbc, PlatformTransactionManager transacciones) {
        this.jdbc = jdbc;
        this.transaccion = new TransactionTemplate(transacciones);
        this.transaccion.setTimeout(10);
    }

    /** true si se creo la notificacion; false si el evento ya se habia procesado. */
    public boolean procesar(EventoReservaConfirmada evento) {
        Boolean nuevo = transaccion.execute(estado -> {
            // xmax = 0 solo en una fila recien insertada: distingue insercion de actualizacion.
            Boolean insertado = jdbc.queryForObject("""
                INSERT INTO evento_procesado (evento_id, tipo) VALUES (?, ?)
                ON CONFLICT (evento_id) DO UPDATE
                SET entregas = evento_procesado.entregas + 1, ultima_en = clock_timestamp()
                RETURNING (xmax = 0)""", Boolean.class, evento.eventoId(), evento.tipo());
            if (!Boolean.TRUE.equals(insertado)) return false;
            jdbc.update("""
                INSERT INTO notificacion (id, evento_id, reserva_id, destinatario, mensaje)
                VALUES (?, ?, ?, ?, ?)""", UUID.randomUUID(), evento.eventoId(), evento.reservaId(),
                evento.cliente(), evento.textoNotificacion());
            return true;
        });
        if (Boolean.TRUE.equals(nuevo)) {
            LOG.info("NOTIFICACION SIMULADA para {}: {}", evento.cliente(), evento.textoNotificacion());
            return true;
        }
        LOG.info("Evento {} repetido: ya estaba procesado, no se vuelve a notificar.", evento.eventoId());
        return false;
    }
}
