package pe.edu.reservas.laboratorio;

import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Cada experimento posee y cierra su pool, incluso si falla o se interrumpe. */
final class Trabajadores implements AutoCloseable {
    private static final AtomicLong GRUPOS = new AtomicLong();
    private final ExecutorService pool;

    Trabajadores(String nombre, int cantidad) {
        long grupo = GRUPOS.incrementAndGet();
        AtomicInteger secuencia = new AtomicInteger();
        pool = Executors.newFixedThreadPool(cantidad, tarea -> {
            Thread hilo = new Thread(tarea, "rutabus-lab-" + nombre + "-" + grupo + "-" + secuencia.incrementAndGet());
            hilo.setDaemon(true); // Respaldo; close() tambien exige que hayan terminado.
            return hilo;
        });
    }
    <T> Future<T> enviar(Callable<T> tarea) { return pool.submit(tarea); }
    static void esperar(List<? extends Future<?>> tareas) throws Exception {
        long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
        for (Future<?> tarea : tareas) {
            long restante = limite - System.nanoTime();
            if (restante <= 0) throw new TimeoutException("El lote no termino a tiempo.");
            tarea.get(restante, TimeUnit.NANOSECONDS);
        }
    }
    @Override public void close() {
        pool.shutdownNow();
        boolean restaurarInterrupcion = Thread.interrupted();
        boolean terminado = pool.isTerminated();
        long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        try {
            while (!terminado && System.nanoTime() < limite) {
                try { terminado = pool.awaitTermination(Math.max(1, limite - System.nanoTime()), TimeUnit.NANOSECONDS); }
                catch (InterruptedException e) { restaurarInterrupcion = true; }
            }
        } finally {
            if (restaurarInterrupcion) Thread.currentThread().interrupt();
        }
        if (!terminado) throw new IllegalStateException("No terminaron los trabajadores del laboratorio.");
    }
}
