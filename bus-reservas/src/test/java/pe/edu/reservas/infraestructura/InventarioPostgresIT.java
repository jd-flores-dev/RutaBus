package pe.edu.reservas.infraestructura;

import static org.junit.jupiter.api.Assertions.*;

import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import pe.edu.reservas.aplicacion.ServicioReservas;
import pe.edu.reservas.dominio.ErrorReserva;
import pe.edu.reservas.dominio.Modelo.*;

/**
 * Los 8 escenarios de InventarioEnMemoriaTest contra PostgreSQL real, mas los casos propios
 * de la version distribuida. El reloj es el de la base (clock_timestamp()): los vencimientos
 * se prueban con retenciones cortas y esperas reales, no adelantando un reloj de Java.
 */
class InventarioPostgresIT {
    static final String VIAJE = "LIM-CAJ-01";
    static final Duration RETENCION_CORTA = Duration.ofMillis(1500);
    static final long ESPERA_VENCIMIENTO_MS = 1800;

    HikariDataSource pool;
    List<Viaje> viajes;

    @BeforeEach void baseLista() {
        pool = PostgresDePrueba.nuevoPool(10);
        viajes = PostgresDePrueba.baseLista(pool).viajes();
    }

    @AfterEach void cerrar() { pool.close(); }

    InventarioPostgres inventario(Duration retencion) {
        return new InventarioPostgres(new JdbcTemplate(pool), new DataSourceTransactionManager(pool), viajes, retencion);
    }

    InventarioPostgres inventario() { return inventario(Duration.ofMinutes(2)); }

    // ---- Los 8 escenarios de InventarioEnMemoriaTest -------------------------------------

    @Test void cienCompradoresSoloObtienenUnaRetencion() throws Exception {
        var inventario = inventario();
        ExecutorService hilos = Executors.newFixedThreadPool(32);
        CountDownLatch inicio = new CountDownLatch(1);
        try {
            List<Future<Boolean>> resultados = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                final int comprador = i;
                resultados.add(hilos.submit(() -> {
                    assertTrue(inicio.await(5, TimeUnit.SECONDS));
                    try { inventario.retener(VIAJE, 8, "Comprador " + comprador); return true; }
                    catch (ErrorReserva error) {
                        assertEquals(ErrorReserva.Tipo.CONFLICTO, error.tipo());
                        return false;
                    }
                }));
            }
            inicio.countDown();
            int exitos = 0;
            for (Future<Boolean> resultado : resultados) if (resultado.get(30, TimeUnit.SECONDS)) exitos++;
            assertEquals(1, exitos);
            assertEquals(EstadoAsiento.RETENIDO, inventario.asientos(VIAJE).get(7).estado());
        } finally { hilos.shutdownNow(); }
    }

    @Test void unaRetencionVencidaNoPuedeConfirmarseNiLiberarLaNueva() throws Exception {
        var inventario = inventario(RETENCION_CORTA);
        Reserva anterior = inventario.retener(VIAJE, 3, "Ana");
        Thread.sleep(ESPERA_VENCIMIENTO_MS);
        Reserva nueva = inventario.retener(VIAJE, 3, "Luis");
        assertEquals(EstadoReserva.EXPIRADA, inventario.consultar(anterior.id()).estado());
        assertThrows(ErrorReserva.class, () -> inventario.confirmar(anterior.id()));
        assertThrows(ErrorReserva.class, () -> inventario.cancelar(anterior.id()));
        assertEquals(EstadoReserva.RETENIDA, inventario.consultar(nueva.id()).estado());
        assertEquals(EstadoReserva.CONFIRMADA, inventario.confirmar(nueva.id()).estado());
    }

    @Test void confirmarEsIdempotenteYUnaVentaNoVence() throws Exception {
        var inventario = inventario(RETENCION_CORTA);
        Reserva reserva = inventario.retener(VIAJE, 4, "Ana");
        Reserva confirmada = inventario.confirmar(reserva.id());
        assertEquals(confirmada, inventario.confirmar(reserva.id()));
        Thread.sleep(ESPERA_VENCIMIENTO_MS);
        inventario.expirar();
        assertEquals(EstadoAsiento.VENDIDO, inventario.asientos(VIAJE).get(3).estado());
        assertThrows(ErrorReserva.class, () -> inventario.cancelar(reserva.id()));
        assertThrows(ErrorReserva.class, () -> inventario.retener(VIAJE, 4, "Luis"));
    }

    @Test void cancelarLiberaSoloSuRetencionYAdmiteReintentos() {
        var inventario = inventario();
        Reserva primera = inventario.retener(VIAJE, 1, "Ana");
        Reserva cancelada = inventario.cancelar(primera.id());
        assertEquals(cancelada, inventario.cancelar(primera.id()));
        Reserva segunda = inventario.retener(VIAJE, 1, "Luis");
        inventario.cancelar(primera.id());
        assertEquals(EstadoReserva.RETENIDA, inventario.consultar(segunda.id()).estado());
    }

    @Test void elMismoNumeroPuedeReservarseEnViajesDiferentes() {
        var inventario = inventario();
        Reserva a = inventario.retener(VIAJE, 8, "Ana");
        Reserva b = inventario.retener("LIM-ICA-01", 8, "Luis");
        assertNotEquals(a.id(), b.id());
    }

    @Test void confirmarYCancelarAlMismoTiempoNoDejanEstadosIncompatibles() throws Exception {
        var inventario = inventario();
        for (int asiento = 1; asiento <= 20; asiento++) {
            Reserva reserva = inventario.retener(VIAJE, asiento, "Ana");
            CyclicBarrier barrera = new CyclicBarrier(2);
            ExecutorService hilos = Executors.newFixedThreadPool(2);
            try {
                Future<Boolean> confirmar = hilos.submit(() -> {
                    barrera.await(5, TimeUnit.SECONDS);
                    try { inventario.confirmar(reserva.id()); return true; }
                    catch (ErrorReserva e) { assertEquals(ErrorReserva.Tipo.CONFLICTO, e.tipo()); return false; }
                });
                Future<Boolean> cancelar = hilos.submit(() -> {
                    barrera.await(5, TimeUnit.SECONDS);
                    try { inventario.cancelar(reserva.id()); return true; }
                    catch (ErrorReserva e) { assertEquals(ErrorReserva.Tipo.CONFLICTO, e.tipo()); return false; }
                });
                assertNotEquals(confirmar.get(10, TimeUnit.SECONDS), cancelar.get(10, TimeUnit.SECONDS));
                Reserva finalizada = inventario.consultar(reserva.id());
                EstadoAsiento esperado = finalizada.estado() == EstadoReserva.CONFIRMADA
                    ? EstadoAsiento.VENDIDO : EstadoAsiento.DISPONIBLE;
                assertEquals(esperado, inventario.asientos(VIAJE).get(asiento - 1).estado());
            } finally { hilos.shutdownNow(); }
        }
    }

    @Test void elSemaforoLimitaLasConfirmacionesYLiberaLosPermisos() throws Exception {
        var inventario = inventario();
        var servicio = new ServicioReservas(inventario, 2, Duration.ofMillis(30));
        List<Reserva> reservas = new ArrayList<>();
        for (int i = 1; i <= 8; i++) reservas.add(inventario.retener(VIAJE, i, "Cliente " + i));
        ExecutorService hilos = Executors.newFixedThreadPool(8);
        try {
            List<Future<Reserva>> tareas = new ArrayList<>();
            for (Reserva reserva : reservas) tareas.add(hilos.submit(() -> servicio.confirmar(reserva.id())));
            for (Future<Reserva> tarea : tareas) assertEquals(EstadoReserva.CONFIRMADA, tarea.get(10, TimeUnit.SECONDS).estado());
            assertEquals(0, servicio.metricas().get("pagosActivos"));
            assertTrue((Integer) servicio.metricas().get("picoPagos") <= 2);
        } finally { hilos.shutdownNow(); }
    }

    @Test void seRechazanDatosInvalidos() {
        var inventario = inventario();
        assertThrows(ErrorReserva.class, () -> inventario.retener(null, 1, "Ana"));
        assertThrows(ErrorReserva.class, () -> inventario.retener(VIAJE, 0, "Ana"));
        int capacidad = inventario.viajes().stream().filter(v -> v.id().equals(VIAJE)).findFirst().orElseThrow().capacidad();
        assertThrows(ErrorReserva.class, () -> inventario.retener(VIAJE, capacidad + 1, "Ana"));
        assertThrows(ErrorReserva.class, () -> inventario.retener(VIAJE, 1, " "));
        assertEquals(ErrorReserva.Tipo.NO_ENCONTRADO,
            assertThrows(ErrorReserva.class, () -> inventario.retener("NO-EXISTE", 1, "Ana")).tipo());
        assertEquals(ErrorReserva.Tipo.NO_ENCONTRADO,
            assertThrows(ErrorReserva.class, () -> inventario.consultar(UUID.randomUUID())).tipo());
    }

    // ---- Casos propios de la version distribuida -----------------------------------------

    /** Hallazgo 6: el rechazo no deshace el vencimiento; EXPIRADA queda guardada en la base. */
    @Test void confirmarUnaRetencionVencidaDevuelveConflictoYGuardaElVencimiento() throws Exception {
        var inventario = inventario(RETENCION_CORTA);
        Reserva reserva = inventario.retener(VIAJE, 5, "Ana");
        Thread.sleep(ESPERA_VENCIMIENTO_MS);
        var error = assertThrows(ErrorReserva.class, () -> inventario.confirmar(reserva.id()));
        assertEquals(ErrorReserva.Tipo.CONFLICTO, error.tipo());
        assertEquals("EXPIRADA", new JdbcTemplate(pool).queryForObject(
            "SELECT estado FROM reserva WHERE id = ?", String.class, reserva.id()));
    }

    /** Hallazgo 8: las fechas vienen de la base (microsegundos); creada y consultada son iguales. */
    @Test void laReservaDevueltaAlCrearEsIgualALaConsultada() {
        var inventario = inventario();
        Reserva creada = inventario.retener(VIAJE, 6, "  Ana  ");
        assertEquals("Ana", creada.cliente());
        assertEquals(creada, inventario.consultar(creada.id()));
        assertEquals(Duration.ofMinutes(2), Duration.between(creada.creadaEn(), creada.venceEn()));
    }

    /** Una retencion vencida que el expirador aun no marco ya se ve libre. */
    @Test void laVistaMuestraLibreUnaRetencionVencidaAunSinExpirador() throws Exception {
        var inventario = inventario(RETENCION_CORTA);
        inventario.retener(VIAJE, 7, "Ana");
        assertEquals(EstadoAsiento.RETENIDO, inventario.asientos(VIAJE).get(6).estado());
        Thread.sleep(ESPERA_VENCIMIENTO_MS);
        assertEquals(EstadoAsiento.DISPONIBLE, inventario.asientos(VIAJE).get(6).estado());
    }

    /** Hallazgo 9: vencer por lotes con SKIP LOCKED; dos expiradores y compradores a la vez, sin deadlock. */
    @Test void dosExpiradoresSimultaneosNoProvocanDeadlock() throws Exception {
        var inventario = inventario(Duration.ofMillis(1000));
        List<String> ids = viajes.stream().map(Viaje::id).limit(30).toList();
        for (String viaje : ids) for (int asiento = 1; asiento <= 20; asiento++) inventario.retener(viaje, asiento, "Ana");
        Thread.sleep(1300);
        try (HikariDataSource otroPool = PostgresDePrueba.nuevoPool(10)) {
            var otraInstancia = new InventarioPostgres(new JdbcTemplate(otroPool),
                new DataSourceTransactionManager(otroPool), viajes, Duration.ofMinutes(2));
            ExecutorService hilos = Executors.newFixedThreadPool(4);
            CountDownLatch inicio = new CountDownLatch(1);
            try {
                List<Future<?>> tareas = List.of(
                    hilos.submit(() -> { inicio.await(); for (int i = 0; i < 5; i++) inventario.expirar(); return null; }),
                    hilos.submit(() -> { inicio.await(); for (int i = 0; i < 5; i++) otraInstancia.expirar(); return null; }),
                    // Compradores que vencen asiento por asiento mientras los expiradores trabajan por lotes.
                    hilos.submit(() -> { inicio.await(); for (String v : ids) otraInstancia.retener(v, 1, "Luis"); return null; }),
                    hilos.submit(() -> { inicio.await(); for (String v : ids) inventario.retener(v, 2, "Eva"); return null; }));
                inicio.countDown();
                for (Future<?> tarea : tareas) tarea.get(60, TimeUnit.SECONDS); // Un deadlock lanzaria una excepcion aqui.
            } finally { hilos.shutdownNow(); }
        }
        JdbcTemplate jdbc = new JdbcTemplate(pool);
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM reserva WHERE estado = 'RETENIDA' AND cliente = 'Ana'", Integer.class));
        assertEquals(600, jdbc.queryForObject("SELECT count(*) FROM reserva WHERE cliente = 'Ana'", Integer.class));
        assertEquals(60, jdbc.queryForObject(
            "SELECT count(*) FROM reserva WHERE estado = 'RETENIDA' AND cliente IN ('Luis', 'Eva')", Integer.class));
    }
}
