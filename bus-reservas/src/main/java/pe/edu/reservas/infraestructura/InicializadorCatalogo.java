package pe.edu.reservas.infraestructura;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.reservas.dominio.Modelo.Viaje;

/**
 * Carga el catalogo en PostgreSQL una sola vez y devuelve el mismo a todas las instancias.
 *
 * La fecha base ("hoy" en Lima) se guarda en la primera carga. Asi LIM-ICA-01 es la
 * misma salida en reservas-1, en reservas-2 y despues de un reinicio (hallazgo 3).
 */
public final class InicializadorCatalogo {
    public record CatalogoCargado(LocalDate fechaBase, List<Viaje> viajes) {}

    static final ZoneId ZONA = ZoneId.of("America/Lima");
    /** Identificador arbitrario del candado consultivo de la carga inicial ("RUTA" en ASCII). */
    private static final long CANDADO_CARGA = 0x52555441L;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaccion;
    private final Clock reloj;

    public InicializadorCatalogo(JdbcTemplate jdbc, PlatformTransactionManager transacciones, Clock reloj) {
        this.jdbc = jdbc;
        this.transaccion = new TransactionTemplate(transacciones);
        this.reloj = reloj.withZone(ZONA);
    }

    public CatalogoCargado inicializar() {
        LocalDate fechaBase = transaccion.execute(estado -> {
            // Sin este candado, dos instancias verian "catalogo vacio" a la vez; la segunda
            // fallaria al insertar la misma fila. Con el, la segunda espera a que la primera
            // confirme y luego lee la fecha ya guardada. Se libera al terminar la transaccion.
            jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> null, CANDADO_CARGA);
            List<LocalDate> guardada = jdbc.query("SELECT fecha_base FROM catalogo",
                (rs, fila) -> rs.getObject(1, LocalDate.class));
            if (!guardada.isEmpty()) return guardada.get(0);

            LocalDate hoy = LocalDate.now(reloj);
            List<Viaje> viajes = CatalogoViajes.crear(relojFijo(hoy));
            jdbc.update("INSERT INTO catalogo (fecha_base) VALUES (?)", hoy);
            jdbc.batchUpdate("""
                INSERT INTO viaje (id, empresa_id, destino, fecha, salida, precio, capacidad)
                VALUES (?, ?, ?, ?, ?, ?, ?)""", viajes, 200, (ps, v) -> {
                    ps.setString(1, v.id());
                    ps.setString(2, v.empresaId());
                    ps.setString(3, v.destino());
                    ps.setObject(4, v.fecha());
                    ps.setObject(5, v.salida());
                    ps.setBigDecimal(6, v.precio());
                    ps.setInt(7, v.capacidad());
                });
            // Un solo INSERT crea los 18,144 asientos.
            jdbc.update("INSERT INTO asiento (viaje_id, numero) SELECT id, generate_series(1, capacidad) FROM viaje");
            return hoy;
        });
        List<Viaje> viajes = CatalogoViajes.crear(relojFijo(fechaBase));
        comprobarCoincidencia(viajes);
        return new CatalogoCargado(fechaBase, viajes);
    }

    /** Un reloj detenido en la fecha base: CatalogoViajes genera siempre las mismas salidas. */
    static Clock relojFijo(LocalDate fechaBase) {
        return Clock.fixed(fechaBase.atStartOfDay(ZONA).toInstant(), ZONA);
    }

    /** Si CatalogoViajes cambio despues de la primera carga, la base y la API no coincidirian. */
    private void comprobarCoincidencia(List<Viaje> viajes) {
        Map<String, Integer> enBase = new HashMap<>();
        jdbc.query("SELECT id, capacidad FROM viaje", rs -> { enBase.put(rs.getString(1), rs.getInt(2)); });
        Map<String, Integer> esperado = new HashMap<>();
        viajes.forEach(v -> esperado.put(v.id(), v.capacidad()));
        if (!enBase.equals(esperado)) {
            throw new IllegalStateException("El catalogo guardado no coincide con CatalogoViajes ("
                + enBase.size() + " viajes en la base, " + esperado.size() + " esperados). "
                + "Reinicia los datos con: docker compose down -v");
        }
    }
}
