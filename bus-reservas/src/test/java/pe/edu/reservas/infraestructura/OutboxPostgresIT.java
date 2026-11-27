package pe.edu.reservas.infraestructura;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import pe.edu.reservas.dominio.ErrorReserva;
import pe.edu.reservas.dominio.Modelo.*;

/** Etapa 7: la venta y su evento se guardan juntos o no se guardan. */
class OutboxPostgresIT {
    HikariDataSource poolA, poolB;
    InventarioPostgres instanciaA, instanciaB;
    JdbcTemplate jdbc;

    @BeforeEach void dosInstancias() {
        poolA = PostgresDePrueba.nuevoPool(10);
        poolB = PostgresDePrueba.nuevoPool(10);
        List<Viaje> viajes = PostgresDePrueba.baseLista(poolA).viajes();
        instanciaA = new InventarioPostgres(new JdbcTemplate(poolA), new DataSourceTransactionManager(poolA),
            viajes, Duration.ofMinutes(2));
        instanciaB = new InventarioPostgres(new JdbcTemplate(poolB), new DataSourceTransactionManager(poolB),
            viajes, Duration.ofMinutes(2));
        jdbc = new JdbcTemplate(poolA);
    }

    @AfterEach void cerrar() { poolA.close(); poolB.close(); }

    int eventos(UUID reserva) {
        return jdbc.queryForObject("SELECT count(*) FROM evento_outbox WHERE agregado_id = ?", Integer.class, reserva);
    }

    @Test void confirmarCreaUnEventoPendienteConLosDatosDeLaVenta() throws Exception {
        Reserva reserva = instanciaA.retener("LIM-CUS-2-3-D1", 7, "Ana");
        Reserva confirmada = instanciaA.confirmar(reserva.id());
        assertEquals(1, eventos(reserva.id()));

        Map<String, Object> fila = jdbc.queryForMap(
            "SELECT id, tipo, payload::text AS payload, publicado_en FROM evento_outbox WHERE agregado_id = ?", reserva.id());
        assertEquals("ReservaConfirmada", fila.get("tipo"));
        assertNull(fila.get("publicado_en"), "Recien creado, el evento esta pendiente de publicar");
        JsonNode payload = new ObjectMapper().readTree((String) fila.get("payload"));
        assertEquals(fila.get("id").toString(), payload.get("eventoId").asText());
        assertEquals(reserva.id().toString(), payload.get("reservaId").asText());
        assertEquals("Ana", payload.get("cliente").asText());
        assertEquals("LIM-CUS-2-3-D1", payload.get("viajeId").asText());
        assertEquals(7, payload.get("asiento").asInt());
        assertEquals("Cusco", payload.get("destino").asText());
        assertEquals(1, payload.get("version").asInt());
        assertTrue(payload.get("confirmadaEn").asText().endsWith("Z"));
        assertEquals(EstadoReserva.CONFIRMADA, confirmada.estado());
    }

    @Test void reconfirmarNoCreaOtroEvento() {
        Reserva reserva = instanciaA.retener("LIM-ICA-01", 3, "Ana");
        instanciaA.confirmar(reserva.id());
        instanciaB.confirmar(reserva.id());
        instanciaA.confirmar(reserva.id());
        assertEquals(1, eventos(reserva.id()));
    }

    @Test void confirmarLaMismaReservaDesdeDosInstanciasALaVezCreaUnSoloEvento() throws Exception {
        for (int asiento = 1; asiento <= 20; asiento++) {
            Reserva reserva = instanciaA.retener("LIM-ICA-01", asiento, "Ana");
            CyclicBarrier barrera = new CyclicBarrier(2);
            ExecutorService hilos = Executors.newFixedThreadPool(2);
            try {
                Future<Reserva> a = hilos.submit(() -> { barrera.await(5, TimeUnit.SECONDS); return instanciaA.confirmar(reserva.id()); });
                Future<Reserva> b = hilos.submit(() -> { barrera.await(5, TimeUnit.SECONDS); return instanciaB.confirmar(reserva.id()); });
                assertEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
            } finally { hilos.shutdownNow(); }
            assertEquals(1, eventos(reserva.id()));
        }
    }

    @Test void cancelarYVencerNoCreanEventos() throws Exception {
        Reserva cancelada = instanciaA.retener("LIM-ICA-01", 1, "Ana");
        instanciaA.cancelar(cancelada.id());
        var corta = new InventarioPostgres(new JdbcTemplate(poolA), new DataSourceTransactionManager(poolA),
            instanciaA.viajes(), Duration.ofMillis(500));
        Reserva vencida = corta.retener("LIM-ICA-01", 2, "Luis");
        Thread.sleep(700);
        corta.expirar();
        assertEquals(EstadoReserva.EXPIRADA, corta.consultar(vencida.id()).estado());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM evento_outbox", Integer.class));
    }

    /**
     * Fallo forzado DESPUES de insertar el evento: la transaccion se deshace completa.
     * No queda venta sin evento ni evento sin venta, y luego se puede confirmar normalmente.
     */
    @Test void unFalloDespuesDeGuardarElEventoNoDejaNiVentaSinEventoNiEventoSinVenta() {
        Reserva reserva = instanciaA.retener("LIM-ICA-01", 9, "Ana");
        jdbc.execute("""
            CREATE FUNCTION falla_simulada() RETURNS trigger LANGUAGE plpgsql AS
            $$ BEGIN RAISE EXCEPTION 'fallo simulado despues de guardar el evento'; END $$;
            CREATE TRIGGER falla_despues_del_evento AFTER INSERT ON evento_outbox
            FOR EACH ROW EXECUTE FUNCTION falla_simulada();""");
        try {
            assertThrows(DataAccessException.class, () -> instanciaA.confirmar(reserva.id()));
            assertEquals(EstadoReserva.RETENIDA, instanciaA.consultar(reserva.id()).estado(), "Sin venta");
            assertEquals(0, eventos(reserva.id()), "Sin evento");
        } finally {
            jdbc.execute("DROP TRIGGER falla_despues_del_evento ON evento_outbox; DROP FUNCTION falla_simulada()");
        }
        assertEquals(EstadoReserva.CONFIRMADA, instanciaA.confirmar(reserva.id()).estado());
        assertEquals(1, eventos(reserva.id()));
    }

    /** Consulta de control bajo carga: cada venta tiene exactamente un evento, y ningun evento sobra. */
    @Test void bajoCargaCadaVentaTieneExactamenteUnEvento() throws Exception {
        ExecutorService hilos = Executors.newFixedThreadPool(24);
        // Pool aparte: si las confirmaciones fueran al mismo pool, podrian quedar en cola detras
        // de tareas que las esperan (bloqueo de la propia prueba).
        ExecutorService confirmadores = Executors.newFixedThreadPool(36);
        List<Future<?>> tareas = new ArrayList<>();
        try {
            for (int asiento = 1; asiento <= 36; asiento++) {
                final int a = asiento;
                tareas.add(hilos.submit(() -> {
                    InventarioPostgres yo = a % 2 == 0 ? instanciaA : instanciaB;
                    InventarioPostgres otra = a % 2 == 0 ? instanciaB : instanciaA;
                    Reserva r = yo.retener("LIM-TRU-3-2-D4", a, "Cliente " + a);
                    // Confirmar y cancelar compiten desde instancias distintas; a veces se reintenta.
                    Future<?> c = confirmadores.submit(() -> { try { yo.confirmar(r.id()); } catch (ErrorReserva e) { } return null; });
                    try { otra.cancelar(r.id()); } catch (ErrorReserva e) { }
                    c.get(10, TimeUnit.SECONDS);
                    try { otra.confirmar(r.id()); } catch (ErrorReserva e) { }
                    return null;
                }));
            }
            for (Future<?> t : tareas) t.get(60, TimeUnit.SECONDS);
        } finally { hilos.shutdownNow(); confirmadores.shutdownNow(); }
        int ventas = jdbc.queryForObject("SELECT count(*) FROM reserva WHERE estado = 'CONFIRMADA'", Integer.class);
        assertTrue(ventas > 0, "La prueba debe producir alguna venta");
        assertEquals(ventas, jdbc.queryForObject("SELECT count(*) FROM evento_outbox", Integer.class));
        assertEquals(0, jdbc.queryForObject("""
            SELECT count(*) FROM reserva r
            WHERE (r.estado = 'CONFIRMADA') <> EXISTS (SELECT 1 FROM evento_outbox e WHERE e.agregado_id = r.id)""",
            Integer.class));
    }
}
