package pe.edu.reservas.laboratorio;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import pe.edu.reservas.dominio.ErrorReserva;
import pe.edu.reservas.infraestructura.InventarioEnMemoria;
import static pe.edu.reservas.laboratorio.ModeloLaboratorio.*;

final class LaboratorioReservas {
    // INTENCIONALMENTE INCORRECTO. Solo se instancia dentro de este experimento.
    // volatile da visibilidad, pero no hace atomico comprobar + asignar.
    private static final class AsientoVulnerable { volatile String comprador; }

    static Datos ejecutar(BitacoraLaboratorio b) throws Exception {
        AsientoVulnerable asiento = new AsientoVulnerable();
        CyclicBarrier ambosLeyeron = new CyclicBarrier(2);
        AtomicInteger aceptadasMal = new AtomicInteger();
        b.registrar("VARIANTE_VULNERABLE", "Dos clientes leeran el mismo asiento libre antes de asignarlo.", 1);
        try (Trabajadores hilos = new Trabajadores("reserva-vulnerable", 2)) {
            Future<Boolean> ana = hilos.enviar(() -> vulnerable("Ana", asiento, ambosLeyeron, aceptadasMal, b));
            Future<Boolean> luis = hilos.enviar(() -> vulnerable("Luis", asiento, ambosLeyeron, aceptadasMal, b));
            Trabajadores.esperar(List.of(ana, luis));
        }

        // Inventario NUEVO para el laboratorio; no es el bean usado por la web.
        var inventario = new InventarioEnMemoria(Clock.systemUTC(), Duration.ofMinutes(2));
        CountDownLatch inicio = new CountDownLatch(1);
        AtomicInteger aceptadasBien = new AtomicInteger(), conflictos = new AtomicInteger();
        b.registrar("VARIANTE_PROTEGIDA", "Misma regla, con el ReentrantLock real del inventario.", 2);
        try (Trabajadores hilos = new Trabajadores("reserva-protegida", 2)) {
            var ana = hilos.enviar(() -> protegida("Ana", inventario, inicio, aceptadasBien, conflictos, b));
            var luis = hilos.enviar(() -> protegida("Luis", inventario, inicio, aceptadasBien, conflictos, b));
            inicio.countDown();
            Trabajadores.esperar(List.of(ana, luis));
        }
        return new Datos(aceptadasMal.get() == 2 && aceptadasBien.get() == 1 && conflictos.get() == 1,
            "El intercalado forzado reproduce dos aceptaciones incorrectas. El inventario protegido admite una y rechaza la otra.",
            Map.of("compradores", 2, "aceptadasVulnerable", aceptadasMal.get(), "aceptadasProtegida", aceptadasBien.get(),
                "conflictosProtegida", conflictos.get(), "intercaladoForzado", true),
            List.of(new Fuente("src/main/java/pe/edu/reservas/laboratorio/LaboratorioReservas.java", "vulnerable"),
                new Fuente("src/main/java/pe/edu/reservas/infraestructura/InventarioEnMemoria.java", "retener")));
    }

    private static boolean vulnerable(String cliente, AsientoVulnerable asiento, CyclicBarrier barrera,
            AtomicInteger aceptadas, BitacoraLaboratorio b) throws Exception {
        boolean libre = asiento.comprador == null;
        b.registrar("LECTURA_LIBRE", cliente + " observa libre=" + libre, 1);
        barrera.await(3, TimeUnit.SECONDS); // Hace reproducible el error; no lo soluciona.
        if (libre) {
            asiento.comprador = cliente;
            aceptadas.incrementAndGet();
            b.registrar("DOBLE_ACEPTACION", cliente + " recibe aceptacion del mismo asiento.", 1);
            return true;
        }
        return false;
    }
    private static boolean protegida(String cliente, InventarioEnMemoria inventario, CountDownLatch inicio,
            AtomicInteger aceptadas, AtomicInteger conflictos, BitacoraLaboratorio b) throws Exception {
        if (!inicio.await(3, TimeUnit.SECONDS)) throw new TimeoutException();
        try {
            inventario.retener("LIM-ICA-01", 20, cliente);
            aceptadas.incrementAndGet();
            b.registrar("RESERVA_CREADA", cliente + " obtiene la retencion.", 2);
            return true;
        } catch (ErrorReserva e) {
            if (e.tipo() != ErrorReserva.Tipo.CONFLICTO) throw e;
            conflictos.incrementAndGet();
            b.registrar("CONFLICTO_ESPERADO", cliente + " encuentra el asiento ocupado.", 2);
            return false;
        }
    }
}
