package pe.edu.reservas.aplicacion;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;
import pe.edu.reservas.dominio.*;
import pe.edu.reservas.dominio.Modelo.*;
import static pe.edu.reservas.dominio.ErrorReserva.Tipo.*;

/** Casos de uso. Ningun lock de asiento se mantiene durante la espera simulada. */
public final class ServicioReservas {
    private final InventarioReservas inventario;
    private final Semaphore pagos;
    private final int limitePagos;
    private final Duration demoraPago;
    private final AtomicInteger pagosActivos = new AtomicInteger();
    private final AtomicInteger picoPagos = new AtomicInteger();
    private final LongAdder intentos = new LongAdder();
    private final LongAdder retenidas = new LongAdder();
    private final LongAdder conflictos = new LongAdder();

    public ServicioReservas(InventarioReservas inventario, int limitePagos, Duration demoraPago) {
        if (limitePagos < 1 || demoraPago.isNegative()) throw new IllegalArgumentException();
        this.inventario = inventario;
        this.limitePagos = limitePagos;
        this.demoraPago = demoraPago;
        pagos = new Semaphore(limitePagos, true);
    }

    public List<Viaje> viajes() { return inventario.viajes(); }
    public List<VistaAsiento> asientos(String viajeId) { return inventario.asientos(viajeId); }

    public Reserva retener(String viajeId, int asiento, String cliente) {
        intentos.increment();
        try {
            Reserva resultado = inventario.retener(viajeId, asiento, cliente);
            retenidas.increment();
            return resultado;
        } catch (ErrorReserva e) {
            if (e.tipo() == CONFLICTO) conflictos.increment();
            throw e;
        }
    }

    public Reserva consultar(UUID id) { return inventario.consultar(id); }
    public Reserva cancelar(UUID id) { return inventario.cancelar(id); }

    public Reserva confirmar(UUID id) {
        Reserva actual = inventario.consultar(id);
        if (actual.estado() == EstadoReserva.CONFIRMADA) return actual;
        if (actual.estado() != EstadoReserva.RETENIDA) {
            throw new ErrorReserva(CONFLICTO, "La retencion ya no esta vigente.");
        }
        return conPermiso(demoraPago, () -> inventario.confirmar(id));
    }

    public Map<String, Object> demostrarAtencion(String cliente) {
        return conPermiso(Duration.ofSeconds(2), () -> Map.of(
            "cliente", cliente, "hilo", Thread.currentThread().getName(),
            "limiteSimultaneo", limitePagos, "mensaje", "Atencion simulada completada"));
    }

    private <T> T conPermiso(Duration demora, Supplier<T> tarea) {
        boolean adquirido = false;
        try {
            adquirido = pagos.tryAcquire(5, TimeUnit.SECONDS);
            if (!adquirido) throw new ErrorReserva(SATURADO, "Servicio ocupado. Intenta nuevamente.");
            int activos = pagosActivos.incrementAndGet();
            picoPagos.accumulateAndGet(activos, Math::max);
            Thread.sleep(demora.toMillis()); // Latencia artificial, NO una mejora de rendimiento.
            return tarea.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ErrorReserva(INTERRUMPIDO, "La operacion fue interrumpida.");
        } finally {
            if (adquirido) {
                pagosActivos.decrementAndGet();
                pagos.release();
            }
        }
    }

    public Map<String, Object> metricas() {
        return Map.of("solicitudesRetencion", intentos.sum(), "retencionesCreadas", retenidas.sum(),
            "conflictos", conflictos.sum(), "pagosActivos", pagosActivos.get(),
            "picoPagos", picoPagos.get(), "limitePagos", limitePagos);
    }
}
