package pe.edu.reservas.infraestructura;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.reservas.dominio.*;
import pe.edu.reservas.dominio.Modelo.*;
import static pe.edu.reservas.dominio.ErrorReserva.Tipo.*;

/**
 * Inventario compartido por todas las instancias. Mantiene las reglas de InventarioEnMemoria,
 * pero el "lock por asiento" es la fila de la tabla asiento bloqueada con SELECT ... FOR UPDATE:
 * lo respetan todas las JVM conectadas a la misma base.
 *
 * Reglas de esta implementacion:
 * - Transacciones cortas con TransactionTemplate; nunca se espera el pago simulado con una
 *   conexion abierta (la espera vive en ServicioReservas, fuera de este adaptador).
 * - Orden comun de locks: primero el asiento, despues la reserva. Evita esperas circulares.
 * - Reloj unico: clock_timestamp() de PostgreSQL, no el reloj de cada JVM (now() seria la hora
 *   de INICIO de la transaccion, atrasada si se espero un lock). Las fechas devueltas salen de la
 *   base, ya en microsegundos: la reserva creada y la consultada son iguales.
 * - Un rechazo se decide dentro de la transaccion y se lanza despues del commit, para no deshacer
 *   un vencimiento que si debe quedar guardado.
 * - Avisos en vivo (v0.5.0): cada cambio de estado de un asiento ejecuta pg_notify en LA MISMA
 *   transaccion. PostgreSQL entrega el aviso solo si hay commit, en el orden de los commits, a
 *   todas las instancias que hacen LISTEN (EscuchaPostgres). Una transaccion deshecha no avisa nada.
 */
public final class InventarioPostgres implements InventarioReservas {
    private static final String COLUMNAS = "id, viaje_id, asiento, cliente, estado, creada_en, vence_en";
    private static final int LOTE_VENCIMIENTO = 500;
    /** Canal de LISTEN/NOTIFY de los cambios de asiento. */
    public static final String CANAL_AVISOS = "rutabus_asientos";
    /** Carga del aviso: JSON armado por PostgreSQL. Los %s son expresiones SQL. */
    private static final String AVISO =
        "json_build_object('viajeId', %s, 'asiento', %s, 'estado', %s, 'venceEn', %s)::text";

    private static final RowMapper<Reserva> RESERVA = (rs, fila) -> new Reserva(
        rs.getObject("id", UUID.class), rs.getString("viaje_id"), rs.getInt("asiento"),
        rs.getString("cliente"), EstadoReserva.valueOf(rs.getString("estado")),
        rs.getObject("creada_en", OffsetDateTime.class).toInstant(),
        rs.getObject("vence_en", OffsetDateTime.class).toInstant());

    /** Resultado de una transaccion: la reserva o el rechazo que se lanzara tras el commit. */
    private record Resultado(Reserva reserva, ErrorReserva rechazo) {
        static Resultado ok(Reserva reserva) { return new Resultado(reserva, null); }
        static Resultado rechazar(String mensaje) { return new Resultado(null, new ErrorReserva(CONFLICTO, mensaje)); }
        Reserva entregar() {
            if (rechazo != null) throw rechazo;
            return reserva;
        }
    }

    private record Fila(Reserva reserva, boolean vencida) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaccion;
    private final List<Viaje> viajes;
    private final Map<String, Integer> capacidades;
    private final double retencionSegundos;

    public InventarioPostgres(JdbcTemplate jdbc, PlatformTransactionManager transacciones,
                              List<Viaje> viajes, Duration retencion) {
        if (retencion.isNegative() || retencion.isZero()) {
            throw new IllegalArgumentException("La retencion debe ser positiva.");
        }
        this.jdbc = jdbc;
        this.transaccion = new TransactionTemplate(transacciones);
        // Ninguna transaccion de reserva deberia durar tanto: si un lock no llega, se aborta.
        this.transaccion.setTimeout(10);
        this.viajes = List.copyOf(viajes);
        this.capacidades = this.viajes.stream()
            .collect(Collectors.toUnmodifiableMap(Viaje::id, Viaje::capacidad));
        this.retencionSegundos = retencion.toMillis() / 1000.0;
    }

    @Override public List<Viaje> viajes() { return viajes; }

    private void validarAsiento(String viajeId, int numero) {
        if (viajeId == null || viajeId.isBlank()) {
            throw new ErrorReserva(INVALIDO, "Indica el identificador del viaje.");
        }
        Integer capacidad = capacidades.get(viajeId);
        if (capacidad == null) throw new ErrorReserva(NO_ENCONTRADO, "El viaje no existe.");
        if (numero < 1 || numero > capacidad) {
            throw new ErrorReserva(INVALIDO, "El numero de asiento no es valido.");
        }
    }

    /** El equivalente distribuido de asiento.lock.lock(): espera si otra transaccion lo tiene. */
    private void bloquearAsiento(String viajeId, int numero) {
        jdbc.query("SELECT numero FROM asiento WHERE viaje_id = ? AND numero = ? FOR UPDATE",
            rs -> null, viajeId, numero);
    }

    /**
     * Aviso del cambio, dentro de la transaccion en curso: sale solo si hay commit.
     * Con el asiento bloqueado, los avisos de un mismo asiento siguen el orden de sus cambios.
     */
    private void avisar(String viajeId, int numero, EstadoAsiento estado, Instant venceEn) {
        jdbc.query("SELECT pg_notify(?, " + AVISO.formatted("?::text", "?::int", "?::text", "?::text") + ")",
            rs -> null, CANAL_AVISOS, viajeId, numero, estado.name(), venceEn == null ? null : venceEn.toString());
    }

    /** Solo se invoca con el asiento bloqueado. Vence su retencion si ya paso la hora. */
    private void expirarSiCorresponde(String viajeId, int numero) {
        int vencidas = jdbc.update("""
            UPDATE reserva SET estado = 'EXPIRADA', actualizada_en = clock_timestamp()
            WHERE viaje_id = ? AND asiento = ? AND estado = 'RETENIDA' AND vence_en <= clock_timestamp()""",
            viajeId, numero);
        if (vencidas > 0) avisar(viajeId, numero, EstadoAsiento.DISPONIBLE, null);
    }

    private Fila leer(UUID id) {
        List<Fila> filas = jdbc.query("SELECT " + COLUMNAS
                + ", (estado = 'RETENIDA' AND vence_en <= clock_timestamp()) AS vencida FROM reserva WHERE id = ?",
            (rs, n) -> new Fila(RESERVA.mapRow(rs, n), rs.getBoolean("vencida")), id);
        if (filas.isEmpty()) throw new ErrorReserva(NO_ENCONTRADO, "La reserva no existe.");
        return filas.get(0);
    }

    @Override public List<VistaAsiento> asientos(String viajeId) {
        if (viajeId == null || !capacidades.containsKey(viajeId)) {
            throw new ErrorReserva(NO_ENCONTRADO, "El viaje no existe.");
        }
        // Vista de solo lectura: una retencion vencida que el expirador aun no marco ya se
        // muestra libre. Igual que en memoria, es una vista por asiento, no una foto atomica global.
        return jdbc.query("""
            SELECT a.numero, r.estado, r.vence_en, (r.vence_en <= clock_timestamp()) AS vencida
            FROM asiento a
            LEFT JOIN reserva r ON r.viaje_id = a.viaje_id AND r.asiento = a.numero
                                AND r.estado IN ('RETENIDA', 'CONFIRMADA')
            WHERE a.viaje_id = ?
            ORDER BY a.numero""", (rs, n) -> {
                String estado = rs.getString("estado");
                int numero = rs.getInt("numero");
                if (estado == null || (estado.equals("RETENIDA") && rs.getBoolean("vencida"))) {
                    return new VistaAsiento(numero, EstadoAsiento.DISPONIBLE, null);
                }
                if (estado.equals("CONFIRMADA")) return new VistaAsiento(numero, EstadoAsiento.VENDIDO, null);
                return new VistaAsiento(numero, EstadoAsiento.RETENIDO,
                    rs.getObject("vence_en", OffsetDateTime.class).toInstant());
            }, viajeId);
    }

    @Override public Reserva retener(String viajeId, int numero, String cliente) {
        if (cliente == null || cliente.isBlank() || cliente.strip().length() > 60) {
            throw new ErrorReserva(INVALIDO, "Indica un nombre de 1 a 60 caracteres.");
        }
        validarAsiento(viajeId, numero);
        String nombre = cliente.strip();
        try {
            return transaccion.execute(estado -> {
                // SECCION CRITICA distribuida: bloquear + vencer + comprobar + crear.
                bloquearAsiento(viajeId, numero);
                expirarSiCorresponde(viajeId, numero);
                Integer activas = jdbc.queryForObject("""
                    SELECT count(*) FROM reserva
                    WHERE viaje_id = ? AND asiento = ? AND estado IN ('RETENIDA', 'CONFIRMADA')""",
                    Integer.class, viajeId, numero);
                if (activas != null && activas > 0) {
                    return Resultado.rechazar("Otro comprador ya retuvo o compro ese asiento.");
                }
                Reserva nueva = jdbc.queryForObject("""
                    WITH reloj AS (SELECT clock_timestamp() AS ahora)
                    INSERT INTO reserva (id, viaje_id, asiento, cliente, estado, creada_en, vence_en, actualizada_en)
                    SELECT ?, ?, ?, ?, 'RETENIDA', ahora, ahora + make_interval(secs => ?), ahora FROM reloj
                    RETURNING """ + " " + COLUMNAS,
                    RESERVA, UUID.randomUUID(), viajeId, numero, nombre, retencionSegundos);
                avisar(viajeId, numero, EstadoAsiento.RETENIDO, nueva.venceEn());
                return Resultado.ok(nueva);
            }).entregar();
        } catch (DuplicateKeyException e) {
            // Segunda defensa: el indice unico parcial rechazo una segunda reserva activa.
            throw new ErrorReserva(CONFLICTO, "Otro comprador ya retuvo o compro ese asiento.");
        }
    }

    @Override public Reserva consultar(UUID id) {
        Fila fila = leer(id);
        if (!fila.vencida()) return fila.reserva();
        Reserva r = fila.reserva();
        transaccion.executeWithoutResult(estado -> {
            bloquearAsiento(r.viajeId(), r.asiento());
            expirarSiCorresponde(r.viajeId(), r.asiento());
        });
        return leer(id).reserva();
    }

    @Override public Reserva confirmar(UUID id) {
        return cambiarEstado(id, actual -> {
            if (actual.estado() == EstadoReserva.CONFIRMADA) return Resultado.ok(actual);
            if (actual.estado() != EstadoReserva.RETENIDA) return Resultado.rechazar("La retencion ya no esta vigente.");
            Reserva confirmada = actualizar(id, EstadoReserva.CONFIRMADA);
            avisar(confirmada.viajeId(), confirmada.asiento(), EstadoAsiento.VENDIDO, null);
            // Outbox: el evento se guarda en ESTA misma transaccion. O se guardan venta y evento,
            // o ninguno de los dos. El envio a RabbitMQ ocurre despues (PublicadorOutbox).
            registrarEventoConfirmada(id);
            return Resultado.ok(confirmada);
        });
    }

    /** Evento ReservaConfirmada con los datos que necesita la notificacion, armado en la base. */
    private void registrarEventoConfirmada(UUID reservaId) {
        jdbc.update("""
            WITH nuevo AS (SELECT gen_random_uuid() AS id)
            INSERT INTO evento_outbox (id, tipo, agregado_id, payload)
            SELECT nuevo.id, 'ReservaConfirmada', r.id, jsonb_build_object(
                'version', 1,
                'eventoId', nuevo.id,
                'tipo', 'ReservaConfirmada',
                'reservaId', r.id,
                'cliente', r.cliente,
                'viajeId', r.viaje_id,
                'asiento', r.asiento,
                'destino', v.destino,
                'empresaId', v.empresa_id,
                'fecha', v.fecha,
                'salida', to_char(v.salida, 'HH24:MI'),
                'precio', v.precio,
                'confirmadaEn', to_char(r.actualizada_en AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'))
            FROM nuevo, reserva r JOIN viaje v ON v.id = r.viaje_id
            WHERE r.id = ?""", reservaId);
    }

    @Override public Reserva cancelar(UUID id) {
        return cambiarEstado(id, actual -> {
            if (actual.estado() == EstadoReserva.CANCELADA) return Resultado.ok(actual);
            if (actual.estado() != EstadoReserva.RETENIDA) {
                return Resultado.rechazar("Solo se puede cancelar una retencion vigente.");
            }
            Reserva cancelada = actualizar(id, EstadoReserva.CANCELADA);
            avisar(cancelada.viajeId(), cancelada.asiento(), EstadoAsiento.DISPONIBLE, null);
            return Resultado.ok(cancelada);
        });
    }

    /** Bloquea asiento y luego reserva (orden comun), vence si corresponde y decide. */
    private Reserva cambiarEstado(UUID id, Function<Reserva, Resultado> decidir) {
        Reserva anterior = leer(id).reserva();
        return transaccion.execute(estado -> {
            bloquearAsiento(anterior.viajeId(), anterior.asiento());
            expirarSiCorresponde(anterior.viajeId(), anterior.asiento());
            Reserva actual = jdbc.queryForObject(
                "SELECT " + COLUMNAS + " FROM reserva WHERE id = ? FOR UPDATE", RESERVA, id);
            return decidir.apply(actual);
        }).entregar(); // Si hubo rechazo, el vencimiento ya quedo confirmado antes de lanzarlo.
    }

    private Reserva actualizar(UUID id, EstadoReserva nuevo) {
        return jdbc.queryForObject("UPDATE reserva SET estado = ?, actualizada_en = clock_timestamp() "
            + "WHERE id = ? RETURNING " + COLUMNAS, RESERVA, nuevo.name(), id);
    }

    /**
     * Vence por lotes solo las retenciones vencidas (indice parcial), sin recorrer los asientos.
     * SKIP LOCKED: si otra instancia o una operacion ya tiene una fila, se salta; asi dos
     * expiradores nunca se esperan entre si ni forman un deadlock.
     * La misma sentencia avisa cada asiento liberado (un pg_notify por fila de RETURNING): cada
     * vencimiento lo avisa una sola instancia, la que lo marco.
     */
    @Override public void expirar() {
        int vencidas;
        int vueltas = 0;
        do {
            vencidas = jdbc.query("""
                WITH vencidas AS (
                    UPDATE reserva SET estado = 'EXPIRADA', actualizada_en = clock_timestamp()
                    WHERE estado = 'RETENIDA' AND id IN (
                        SELECT id FROM reserva
                        WHERE estado = 'RETENIDA' AND vence_en <= clock_timestamp()
                        ORDER BY vence_en
                        LIMIT ?
                        FOR UPDATE SKIP LOCKED)
                    RETURNING viaje_id, asiento)
                SELECT pg_notify(?, """ + AVISO.formatted("viaje_id", "asiento", "'DISPONIBLE'", "NULL::text") + """
                ) FROM vencidas""", rs -> {
                    int filas = 0;
                    while (rs.next()) filas++;
                    return filas;
                }, LOTE_VENCIMIENTO, CANAL_AVISOS);
        } while (vencidas == LOTE_VENCIMIENTO && ++vueltas < 20);
    }
}
