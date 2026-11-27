package pe.edu.reservas;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import pe.edu.reservas.aplicacion.ServicioReservas;
import pe.edu.reservas.dominio.*;
import pe.edu.reservas.dominio.Modelo.*;
import pe.edu.reservas.infraestructura.InventarioEnMemoria;
import static org.junit.jupiter.api.Assertions.*;

class InventarioEnMemoriaTest {
    static final String VIAJE = "LIM-CAJ-01";
    static class RelojMutable extends Clock {
        private final AtomicReference<Instant> ahora = new AtomicReference<>(Instant.parse("2026-10-16T20:00:00Z"));
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return ahora.get(); }
        void avanzar(Duration duracion) { ahora.updateAndGet(i -> i.plus(duracion)); }
    }

    @Test void cienCompradoresSoloObtienenUnaRetencion() throws Exception {
        var inventario = new InventarioEnMemoria(Clock.systemUTC(), Duration.ofMinutes(2));
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch inicio = new CountDownLatch(1);
        try {
            List<Future<Boolean>> resultados = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                final int comprador = i;
                resultados.add(pool.submit(() -> {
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
            for (Future<Boolean> resultado : resultados) if (resultado.get(10, TimeUnit.SECONDS)) exitos++;
            assertEquals(1, exitos);
            assertEquals(EstadoAsiento.RETENIDO, inventario.asientos(VIAJE).get(7).estado());
        } finally { pool.shutdownNow(); }
    }

    @Test void unaRetencionVencidaNoPuedeConfirmarseNiLiberarLaNueva() {
        var reloj = new RelojMutable();
        var inventario = new InventarioEnMemoria(reloj, Duration.ofMinutes(2));
        Reserva anterior = inventario.retener(VIAJE, 3, "Ana");
        reloj.avanzar(Duration.ofMinutes(2));
        Reserva nueva = inventario.retener(VIAJE, 3, "Luis");
        assertEquals(EstadoReserva.EXPIRADA, inventario.consultar(anterior.id()).estado());
        assertThrows(ErrorReserva.class, () -> inventario.confirmar(anterior.id()));
        assertThrows(ErrorReserva.class, () -> inventario.cancelar(anterior.id()));
        assertEquals(EstadoReserva.RETENIDA, inventario.consultar(nueva.id()).estado());
        assertEquals(EstadoReserva.CONFIRMADA, inventario.confirmar(nueva.id()).estado());
    }

    @Test void confirmarEsIdempotenteYUnaVentaNoVence() {
        var reloj = new RelojMutable();
        var inventario = new InventarioEnMemoria(reloj, Duration.ofMinutes(2));
        Reserva reserva = inventario.retener(VIAJE, 4, "Ana");
        Reserva confirmada = inventario.confirmar(reserva.id());
        assertEquals(confirmada, inventario.confirmar(reserva.id()));
        reloj.avanzar(Duration.ofDays(1));
        inventario.expirar();
        assertEquals(EstadoAsiento.VENDIDO, inventario.asientos(VIAJE).get(3).estado());
        assertThrows(ErrorReserva.class, () -> inventario.cancelar(reserva.id()));
        assertThrows(ErrorReserva.class, () -> inventario.retener(VIAJE, 4, "Luis"));
    }

    @Test void cancelarLiberaSoloSuRetencionYAdmiteReintentos() {
        var inventario = new InventarioEnMemoria(Clock.systemUTC(), Duration.ofMinutes(2));
        Reserva primera = inventario.retener(VIAJE, 1, "Ana");
        Reserva cancelada = inventario.cancelar(primera.id());
        assertEquals(cancelada, inventario.cancelar(primera.id()));
        Reserva segunda = inventario.retener(VIAJE, 1, "Luis");
        inventario.cancelar(primera.id());
        assertEquals(EstadoReserva.RETENIDA, inventario.consultar(segunda.id()).estado());
    }

    @Test void elMismoNumeroPuedeReservarseEnViajesDiferentes() {
        var inventario = new InventarioEnMemoria(Clock.systemUTC(), Duration.ofMinutes(2));
        Reserva a = inventario.retener(VIAJE, 8, "Ana");
        Reserva b = inventario.retener("LIM-ICA-01", 8, "Luis");
        assertNotEquals(a.id(), b.id());
    }

    @Test void confirmarYCancelarAlMismoTiempoNoDejanEstadosIncompatibles() throws Exception {
        var inventario = new InventarioEnMemoria(Clock.systemUTC(), Duration.ofMinutes(2));
        Reserva reserva = inventario.retener(VIAJE, 2, "Ana");
        CyclicBarrier barrera = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> confirmar = pool.submit(() -> {
                barrera.await(5, TimeUnit.SECONDS);
                try { inventario.confirmar(reserva.id()); return true; }
                catch (ErrorReserva e) { assertEquals(ErrorReserva.Tipo.CONFLICTO, e.tipo()); return false; }
            });
            Future<Boolean> cancelar = pool.submit(() -> {
                barrera.await(5, TimeUnit.SECONDS);
                try { inventario.cancelar(reserva.id()); return true; }
                catch (ErrorReserva e) { assertEquals(ErrorReserva.Tipo.CONFLICTO, e.tipo()); return false; }
            });
            assertNotEquals(confirmar.get(10, TimeUnit.SECONDS), cancelar.get(10, TimeUnit.SECONDS));
            Reserva finalizada = inventario.consultar(reserva.id());
            EstadoAsiento esperado = finalizada.estado() == EstadoReserva.CONFIRMADA
                ? EstadoAsiento.VENDIDO : EstadoAsiento.DISPONIBLE;
            assertEquals(esperado, inventario.asientos(VIAJE).get(1).estado());
        } finally { pool.shutdownNow(); }
    }

    @Test void elSemaforoLimitaLasConfirmacionesYLiberaLosPermisos() throws Exception {
        var inventario = new InventarioEnMemoria(Clock.systemUTC(), Duration.ofMinutes(2));
        var servicio = new ServicioReservas(inventario, 2, Duration.ofMillis(30));
        List<Reserva> reservas = new ArrayList<>();
        for (int i = 1; i <= 8; i++) reservas.add(inventario.retener(VIAJE, i, "Cliente " + i));
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Reserva>> tareas = new ArrayList<>();
            for (Reserva reserva : reservas) tareas.add(pool.submit(() -> servicio.confirmar(reserva.id())));
            for (Future<Reserva> tarea : tareas) assertEquals(EstadoReserva.CONFIRMADA, tarea.get(5, TimeUnit.SECONDS).estado());
            assertEquals(0, servicio.metricas().get("pagosActivos"));
            assertTrue((Integer) servicio.metricas().get("picoPagos") <= 2);
        } finally { pool.shutdownNow(); }
    }

    @Test void seRechazanDatosInvalidos() {
        var inventario = new InventarioEnMemoria(Clock.systemUTC(), Duration.ofMinutes(2));
        assertThrows(ErrorReserva.class, () -> inventario.retener(null, 1, "Ana"));
        assertThrows(ErrorReserva.class, () -> inventario.retener(VIAJE, 0, "Ana"));
        int capacidad = inventario.viajes().stream().filter(v -> v.id().equals(VIAJE)).findFirst().orElseThrow().capacidad();
        assertThrows(ErrorReserva.class, () -> inventario.retener(VIAJE, capacidad + 1, "Ana"));
        assertThrows(ErrorReserva.class, () -> inventario.retener(VIAJE, 1, " "));
    }
}
