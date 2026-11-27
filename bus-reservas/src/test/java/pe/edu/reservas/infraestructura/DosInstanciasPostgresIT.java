package pe.edu.reservas.infraestructura;

import static org.junit.jupiter.api.Assertions.*;

import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import pe.edu.reservas.dominio.ErrorReserva;
import pe.edu.reservas.dominio.Modelo.*;

/**
 * Dos "instancias" (dos InventarioPostgres con pools de conexiones distintos, como reservas-1 y
 * reservas-2) compiten por el mismo inventario. Ningun lock de Java se comparte entre ellas:
 * la exclusividad la garantiza solo PostgreSQL.
 */
class DosInstanciasPostgresIT {
    /** Consulta de control: asientos con mas de una reserva activa. Debe ser siempre 0. */
    static final String DUPLICADOS = """
        SELECT count(*) FROM (
            SELECT viaje_id, asiento FROM reserva WHERE estado IN ('RETENIDA', 'CONFIRMADA')
            GROUP BY viaje_id, asiento HAVING count(*) > 1) d""";

    HikariDataSource poolA, poolB;
    InventarioPostgres instanciaA, instanciaB;

    @BeforeEach void dosInstancias() {
        poolA = PostgresDePrueba.nuevoPool(10);
        poolB = PostgresDePrueba.nuevoPool(10);
        List<Viaje> viajes = PostgresDePrueba.baseLista(poolA).viajes();
        instanciaA = new InventarioPostgres(new JdbcTemplate(poolA), new DataSourceTransactionManager(poolA),
            viajes, Duration.ofMinutes(2));
        instanciaB = new InventarioPostgres(new JdbcTemplate(poolB), new DataSourceTransactionManager(poolB),
            viajes, Duration.ofMinutes(2));
    }

    @AfterEach void cerrar() { poolA.close(); poolB.close(); }

    InventarioPostgres instancia(int n) { return n % 2 == 0 ? instanciaA : instanciaB; }

    @Test void cienSolicitudesRepartidasEnDosInstanciasDanUnGanadorY99Conflictos() throws Exception {
        ExecutorService hilos = Executors.newFixedThreadPool(100);
        CountDownLatch listos = new CountDownLatch(100), inicio = new CountDownLatch(1);
        AtomicInteger conflictos = new AtomicInteger(), otros = new AtomicInteger();
        List<Future<Reserva>> resultados = new ArrayList<>();
        try {
            for (int i = 0; i < 100; i++) {
                final int n = i;
                resultados.add(hilos.submit(() -> {
                    listos.countDown();
                    inicio.await(10, TimeUnit.SECONDS);
                    try { return instancia(n).retener("LIM-ICA-01", 20, "Prueba-" + n); }
                    catch (ErrorReserva e) {
                        (e.tipo() == ErrorReserva.Tipo.CONFLICTO ? conflictos : otros).incrementAndGet();
                        return null;
                    }
                }));
            }
            assertTrue(listos.await(10, TimeUnit.SECONDS));
            inicio.countDown();
            List<Reserva> ganadores = new ArrayList<>();
            for (Future<Reserva> r : resultados) {
                Reserva reserva = r.get(60, TimeUnit.SECONDS);
                if (reserva != null) ganadores.add(reserva);
            }
            assertEquals(1, ganadores.size(), "Debe haber exactamente un ganador");
            assertEquals(99, conflictos.get());
            assertEquals(0, otros.get());
            // La otra instancia ve la misma retencion: el estado es compartido.
            assertEquals(ganadores.get(0), instanciaA.consultar(ganadores.get(0).id()));
            assertEquals(ganadores.get(0), instanciaB.consultar(ganadores.get(0).id()));
        } finally { hilos.shutdownNow(); }
        assertEquals(0, new JdbcTemplate(poolA).queryForObject(DUPLICADOS, Integer.class));
    }

    @Test void muchosAsientosConCompradoresEnAmbasInstanciasNuncaSeDuplican() throws Exception {
        ExecutorService hilos = Executors.newFixedThreadPool(40);
        CountDownLatch inicio = new CountDownLatch(1);
        Map<Integer, AtomicInteger> ganadoresPorAsiento = new ConcurrentHashMap<>();
        List<Future<?>> tareas = new ArrayList<>();
        try {
            for (int asiento = 1; asiento <= 30; asiento++) {
                for (int comprador = 0; comprador < 10; comprador++) {
                    final int a = asiento, c = comprador;
                    tareas.add(hilos.submit(() -> {
                        inicio.await(10, TimeUnit.SECONDS);
                        try {
                            instancia(c).retener("LIM-ARE-1-1-D2", a, "Comprador " + c);
                            ganadoresPorAsiento.computeIfAbsent(a, k -> new AtomicInteger()).incrementAndGet();
                        } catch (ErrorReserva e) { assertEquals(ErrorReserva.Tipo.CONFLICTO, e.tipo()); }
                        return null;
                    }));
                }
            }
            inicio.countDown();
            for (Future<?> t : tareas) t.get(60, TimeUnit.SECONDS);
        } finally { hilos.shutdownNow(); }
        assertEquals(30, ganadoresPorAsiento.size());
        ganadoresPorAsiento.forEach((asiento, ganadores) -> assertEquals(1, ganadores.get(), "Asiento " + asiento));
        assertEquals(0, new JdbcTemplate(poolA).queryForObject(DUPLICADOS, Integer.class));
    }

    @Test void confirmarEnUnaInstanciaYCancelarEnLaOtraALaVezDejaUnSoloResultado() throws Exception {
        for (int asiento = 1; asiento <= 20; asiento++) {
            Reserva reserva = instanciaA.retener("LIM-ICA-01", asiento, "Ana");
            CyclicBarrier barrera = new CyclicBarrier(2);
            ExecutorService hilos = Executors.newFixedThreadPool(2);
            try {
                Future<Boolean> confirmar = hilos.submit(() -> {
                    barrera.await(5, TimeUnit.SECONDS);
                    try { instanciaA.confirmar(reserva.id()); return true; }
                    catch (ErrorReserva e) { return false; }
                });
                Future<Boolean> cancelar = hilos.submit(() -> {
                    barrera.await(5, TimeUnit.SECONDS);
                    try { instanciaB.cancelar(reserva.id()); return true; }
                    catch (ErrorReserva e) { return false; }
                });
                assertNotEquals(confirmar.get(10, TimeUnit.SECONDS), cancelar.get(10, TimeUnit.SECONDS));
            } finally { hilos.shutdownNow(); }
            EstadoReserva final_ = instanciaB.consultar(reserva.id()).estado();
            assertTrue(final_ == EstadoReserva.CONFIRMADA || final_ == EstadoReserva.CANCELADA);
            EstadoAsiento esperado = final_ == EstadoReserva.CONFIRMADA ? EstadoAsiento.VENDIDO : EstadoAsiento.DISPONIBLE;
            assertEquals(esperado, instanciaA.asientos("LIM-ICA-01").get(asiento - 1).estado());
        }
        assertEquals(0, new JdbcTemplate(poolA).queryForObject(DUPLICADOS, Integer.class));
    }
}
