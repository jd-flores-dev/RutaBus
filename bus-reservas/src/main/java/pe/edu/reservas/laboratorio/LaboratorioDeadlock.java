package pe.edu.reservas.laboratorio;

import java.lang.management.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import static pe.edu.reservas.laboratorio.ModeloLaboratorio.*;

final class LaboratorioDeadlock {
    static Datos ejecutar(BitacoraLaboratorio b) throws Exception {
        ReentrantLock asiento = new ReentrantLock(), pago = new ReentrantLock();
        CyclicBarrier primerosTomados = new CyclicBarrier(2);
        CountDownLatch preparados = new CountDownLatch(2);
        Queue<Long> ids = new ConcurrentLinkedQueue<>();
        boolean detectado = false;
        int hilosEnCiclo = 0;
        ThreadMXBean monitor = ManagementFactory.getThreadMXBean();
        b.registrar("ORDEN_INVERSO", "A toma asiento y espera pago; B toma pago y espera asiento.", 1);
        try (Trabajadores hilos = new Trabajadores("deadlock", 2)) {
            hilos.enviar(() -> bloquear(asiento, pago, "asiento", "pago", primerosTomados, preparados, ids, b));
            hilos.enviar(() -> bloquear(pago, asiento, "pago", "asiento", primerosTomados, preparados, ids, b));
            if (!preparados.await(3, TimeUnit.SECONDS)) throw new TimeoutException("No se tomaron los primeros locks.");
            long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (!detectado && System.nanoTime() < limite) {
                long[] bloqueados = monitor.findDeadlockedThreads();
                if (bloqueados != null) {
                    long[] propios = Arrays.stream(bloqueados).filter(ids::contains).toArray();
                    if (propios.length == 2) {
                        detectado = true;
                        hilosEnCiclo = propios.length;
                        for (ThreadInfo info : monitor.getThreadInfo(propios, true, true)) {
                            if (info != null) b.registrar("DEADLOCK_DETECTADO", info.getThreadName()
                                + " espera a " + info.getLockOwnerName() + " en " + info.getLockName(), 1);
                        }
                    }
                }
                if (!detectado) Thread.sleep(10);
            }
            // close() interrumpe lockInterruptibly y espera la terminacion de ambos.
        }
        boolean liberados = !asiento.isLocked() && !pago.isLocked();
        b.registrar("LIMPIEZA", "Experimento detenido; locks liberados=" + liberados, 1);

        AtomicInteger completadas = new AtomicInteger();
        CountDownLatch inicio = new CountDownLatch(1);
        b.registrar("ORDEN_COMUN", "Ambas operaciones toman asiento y despues pago, con tryLock y espera limitada.", 2);
        try (Trabajadores hilos = new Trabajadores("deadlock-corregido", 2)) {
            var a = hilos.enviar(() -> ordenada(asiento, pago, inicio, completadas, b));
            var c = hilos.enviar(() -> ordenada(asiento, pago, inicio, completadas, b));
            inicio.countDown();
            Trabajadores.esperar(List.of(a, c));
        }
        return new Datos(detectado && liberados && completadas.get() == 2,
            "La JVM detecta un ciclo real entre dos hilos. Se interrumpe el experimento y ambas operaciones terminan con orden comun y tryLock(timeout).",
            Map.of("deadlockDetectado", detectado, "hilosEnCiclo", hilosEnCiclo, "hilosLiberados", liberados,
                "operacionesCorregidas", completadas.get(), "limiteEsperaMs", 1000),
            List.of(new Fuente("src/main/java/pe/edu/reservas/laboratorio/LaboratorioDeadlock.java", "bloquear / ordenada / findDeadlockedThreads")));
    }

    private static boolean bloquear(ReentrantLock primero, ReentrantLock segundo, String nombrePrimero,
            String nombreSegundo, CyclicBarrier barrera, CountDownLatch preparados, Queue<Long> ids,
            BitacoraLaboratorio b) throws Exception {
        ids.add(Thread.currentThread().getId());
        try {
            primero.lockInterruptibly();
            try {
                b.registrar("PRIMER_LOCK", "Posee " + nombrePrimero + "; esperara " + nombreSegundo, 1);
                preparados.countDown();
                barrera.await(3, TimeUnit.SECONDS);
                segundo.lockInterruptibly(); // Espera circular REAL, cancelable por el supervisor.
                try { return true; }
                finally { segundo.unlock(); }
            } finally { primero.unlock(); }
        } catch (InterruptedException e) {
            b.registrar("HILO_INTERRUMPIDO", "Se libera " + nombrePrimero + " al detener el experimento.", 1);
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static boolean ordenada(ReentrantLock asiento, ReentrantLock pago, CountDownLatch inicio,
            AtomicInteger completadas, BitacoraLaboratorio b) throws Exception {
        if (!inicio.await(3, TimeUnit.SECONDS)) throw new TimeoutException();
        if (!asiento.tryLock(1, TimeUnit.SECONDS)) throw new TimeoutException("Asiento ocupado.");
        try {
            if (!pago.tryLock(1, TimeUnit.SECONDS)) throw new TimeoutException("Pago ocupado.");
            try {
                Thread.sleep(25);
                completadas.incrementAndGet();
                b.registrar("OPERACION_CORREGIDA", "Asiento y pago adquiridos en el mismo orden; operacion terminada.", 2);
                return true;
            } finally { pago.unlock(); }
        } finally { asiento.unlock(); }
    }
}
