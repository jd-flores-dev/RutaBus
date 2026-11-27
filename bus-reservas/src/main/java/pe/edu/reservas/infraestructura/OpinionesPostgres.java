package pe.edu.reservas.infraestructura;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.reservas.aplicacion.AlmacenOpiniones;
import pe.edu.reservas.dominio.Modelo.Opinion;

/**
 * Opiniones compartidas por todas las instancias. La regla "una opinion por navegador y
 * empresa" la garantiza la restriccion unica con un INSERT ... ON CONFLICT DO UPDATE atomico:
 * dos guardados simultaneos del mismo navegador, aunque lleguen a instancias distintas,
 * terminan en una sola fila, sin locks de Java.
 */
public final class OpinionesPostgres implements AlmacenOpiniones {
    private static final RowMapper<Opinion> OPINION = (rs, fila) -> new Opinion(
        rs.getObject("id", UUID.class), rs.getString("autor"), rs.getInt("estrellas"),
        rs.getString("comentario"), rs.getObject("fecha", OffsetDateTime.class).toInstant());

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaccion;

    public OpinionesPostgres(JdbcTemplate jdbc, PlatformTransactionManager transacciones) {
        this.jdbc = jdbc;
        this.transaccion = new TransactionTemplate(transacciones);
        this.transaccion.setTimeout(10);
    }

    @Override public List<Opinion> guardar(String empresaId, UUID clienteId, String autor, int estrellas,
                                           String comentario, Instant fecha) {
        return transaccion.execute(estado -> {
            // Al editar, el id original se conserva: no aparece en DO UPDATE SET.
            jdbc.update("""
                INSERT INTO opinion (id, empresa_id, cliente_id, autor, estrellas, comentario, fecha)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT ON CONSTRAINT una_opinion_por_navegador DO UPDATE
                SET autor = EXCLUDED.autor, estrellas = EXCLUDED.estrellas,
                    comentario = EXCLUDED.comentario, fecha = EXCLUDED.fecha""",
                UUID.randomUUID(), empresaId, clienteId, autor, estrellas, comentario,
                OffsetDateTime.ofInstant(fecha, ZoneOffset.UTC));
            // Misma transaccion: la lista incluye la opinion recien guardada.
            return opiniones(empresaId);
        });
    }

    @Override public List<Opinion> opiniones(String empresaId) {
        return jdbc.query("SELECT id, autor, estrellas, comentario, fecha FROM opinion WHERE empresa_id = ?",
            OPINION, empresaId);
    }
}
