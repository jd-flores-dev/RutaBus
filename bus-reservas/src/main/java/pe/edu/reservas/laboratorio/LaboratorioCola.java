package pe.edu.reservas.laboratorio;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static pe.edu.reservas.laboratorio.ModeloLaboratorio.*;

final class LaboratorioCola {
    static Datos ejecutar(BitacoraLaboratorio b) throws Exception {
        BlockingQueue<Integer> cola = new ArrayBlockingQueue<>(3, true);
        ConcurrentMap<Integer, Integer> procesadas = new ConcurrentHashMap<>();
        CountDownLatch primerLlenado = new CountDownLatch(1);
        AtomicInteger pico = new AtomicInteger();
        try (Trabajadores hilos = new Trabajadores("cola", 3)) {
            Future<Boolean> productor = hilos.enviar(() -> {
                for (int i = 1; i <= 12; i++) {
                    if (cola.remainingCapacity() == 0) b.registrar("COLA_LLENA", "Buffer completo observado; put espera si no hay espacio.", 1);
                    cola.put(i); // Backpressure: espera espacio, sin descartar solicitudes.
                    pico.accumulateAndGet(cola.size(), Math::max);
                    b.registrar("ENCOLAR", "Solicitud " + i, 1);
                    if (i == 3) primerLlenado.countDown();
                }
                cola.put(-1); cola.put(-1); // Una senal de fin para cada consumidor.
                return true;
            });
            // Primer llenado controlado para hacer visible la capacidad del buffer.
            if (!primerLlenado.await(3, TimeUnit.SECONDS)) throw new TimeoutException();
            List<Future<?>> tareas = new ArrayList<>();
            tareas.add(productor);
            for (int i = 0; i < 2; i++) {
                tareas.add(hilos.enviar(() -> {
                    while (true) {
                        int solicitud = cola.take(); // Espera datos sin un bucle de sondeo.
                        if (solicitud == -1) return true;
                        b.registrar("CONSUMIR", "Procesando solicitud " + solicitud, 1);
                        Thread.sleep(25);
                        procesadas.merge(solicitud, 1, Integer::sum);
                        b.registrar("PROCESADA", "Solicitud " + solicitud + " completada.", 1);
                    }
                }));
            }
            Trabajadores.esperar(tareas);
        }
        boolean unaVez = procesadas.size() == 12 && procesadas.values().stream().allMatch(n -> n == 1);
        return new Datos(unaVez && cola.isEmpty() && pico.get() <= 3,
            "Un productor envia doce trabajos a una ArrayBlockingQueue de capacidad tres. Dos consumidores los procesan una vez cada uno; put/take coordinan espera por espacio o datos. La cola es local a esta JVM.",
            Map.of("solicitudes", 12, "consumidores", 2, "capacidad", 3, "procesadas", procesadas.size(),
                "sinDuplicados", unaVez, "picoColaObservado", pico.get(), "pendientesAlFinal", cola.size()),
            List.of(new Fuente("src/main/java/pe/edu/reservas/laboratorio/LaboratorioCola.java", "ArrayBlockingQueue / put / take")));
    }
}
