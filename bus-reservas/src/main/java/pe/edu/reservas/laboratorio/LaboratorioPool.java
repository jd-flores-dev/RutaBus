package pe.edu.reservas.laboratorio;

import java.util.*;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import static pe.edu.reservas.laboratorio.ModeloLaboratorio.*;

final class LaboratorioPool {
    static Datos ejecutar(BitacoraLaboratorio b) throws Exception {
        int cantidad = 12, trabajadores = 3;
        List<Integer> secuencial = new ArrayList<>(), concurrente = new ArrayList<>();
        AtomicInteger activos = new AtomicInteger(), pico = new AtomicInteger();
        long inicio = System.nanoTime();
        for (int i = 1; i <= cantidad; i++) secuencial.add(procesar(i, "secuencial", activos, pico, b));
        double secuencialMs = (System.nanoTime() - inicio) / 1_000_000.0;
        pico.set(0);
        inicio = System.nanoTime();
        try (Trabajadores hilos = new Trabajadores("pool", trabajadores)) {
            List<Future<Integer>> tareas = new ArrayList<>();
            for (int i = 1; i <= cantidad; i++) {
                final int solicitud = i;
                tareas.add(hilos.enviar(() -> procesar(solicitud, "pool", activos, pico, b)));
            }
            Trabajadores.esperar(tareas);
            for (Future<Integer> tarea : tareas) concurrente.add(tarea.get());
        }
        double concurrenteMs = (System.nanoTime() - inicio) / 1_000_000.0;
        return new Datos(secuencial.equals(concurrente) && concurrente.size() == cantidad && activos.get() == 0,
            "Se ejecutan las mismas 12 tareas independientes con 60 ms de espera artificial cada una. El tiempo del pool incluye su creacion y cierre. Es una medicion local, no una prueba de ventas por segundo.",
            Map.of("tareasPorModo", cantidad, "trabajadores", trabajadores, "demoraPorTareaMs", 60,
                "secuencialMs", BitacoraLaboratorio.redondear(secuencialMs), "concurrenteMs", BitacoraLaboratorio.redondear(concurrenteMs),
                "aceleracionObservada", BitacoraLaboratorio.redondear(secuencialMs / concurrenteMs), "picoConcurrente", pico.get()),
            List.of(new Fuente("src/main/java/pe/edu/reservas/laboratorio/LaboratorioPool.java", "ejecutar / procesar"),
                new Fuente("src/main/java/pe/edu/reservas/laboratorio/Trabajadores.java", "newFixedThreadPool")));
    }
    private static int procesar(int solicitud, String modo, AtomicInteger activos, AtomicInteger pico,
            BitacoraLaboratorio b) throws InterruptedException {
        int actual = activos.incrementAndGet();
        pico.accumulateAndGet(actual, Math::max);
        b.registrar("INICIO_TAREA", modo + " / solicitud " + solicitud, modo.equals("secuencial") ? 1 : 2);
        try {
            Thread.sleep(60); // Misma espera en ambos modos; carga simulada de I/O.
            return solicitud * solicitud;
        } finally {
            activos.decrementAndGet();
            b.registrar("FIN_TAREA", modo + " / solicitud " + solicitud, modo.equals("secuencial") ? 1 : 2);
        }
    }
}
