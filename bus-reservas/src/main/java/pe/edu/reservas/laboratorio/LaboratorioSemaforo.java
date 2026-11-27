package pe.edu.reservas.laboratorio;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static pe.edu.reservas.laboratorio.ModeloLaboratorio.*;

final class LaboratorioSemaforo {
    static Datos ejecutar(BitacoraLaboratorio b) throws Exception {
        Semaphore puestos = new Semaphore(3, true);
        AtomicInteger activos = new AtomicInteger(), pico = new AtomicInteger(), atendidos = new AtomicInteger();
        CountDownLatch preparados = new CountDownLatch(10), inicio = new CountDownLatch(1);
        try (Trabajadores hilos = new Trabajadores("semaforo", 10)) {
            List<Future<Boolean>> tareas = new ArrayList<>();
            for (int i = 1; i <= 10; i++) {
                final int cliente = i;
                tareas.add(hilos.enviar(() -> {
                    preparados.countDown();
                    if (!inicio.await(3, TimeUnit.SECONDS)) throw new TimeoutException();
                    b.registrar("ESPERA_PUESTO", "Cliente " + cliente + " solicita un permiso.", 1);
                    if (!puestos.tryAcquire(3, TimeUnit.SECONDS)) throw new TimeoutException();
                    try {
                        int actual = activos.incrementAndGet();
                        pico.accumulateAndGet(actual, Math::max);
                        b.registrar("INICIO_ATENCION", "Cliente " + cliente + "; activos=" + actual, 1);
                        try { Thread.sleep(80); atendidos.incrementAndGet(); }
                        finally { activos.decrementAndGet(); }
                        b.registrar("FIN_ATENCION", "Cliente " + cliente + " termina y devuelve su permiso.", 1);
                    } finally { puestos.release(); }
                    return true;
                }));
            }
            if (!preparados.await(3, TimeUnit.SECONDS)) throw new TimeoutException();
            inicio.countDown();
            Trabajadores.esperar(tareas);
        }
        return new Datos(atendidos.get() == 10 && pico.get() <= 3 && activos.get() == 0 && puestos.availablePermits() == 3,
            "Diez clientes compiten por tres puestos de atencion. Los permisos se devuelven al finalizar; el pico observado no supera tres.",
            Map.of("clientes", 10, "permisos", 3, "atendidos", atendidos.get(), "picoActivo", pico.get(), "permisosAlFinal", puestos.availablePermits()),
            List.of(new Fuente("src/main/java/pe/edu/reservas/laboratorio/LaboratorioSemaforo.java", "tryAcquire / release"),
                new Fuente("src/main/java/pe/edu/reservas/aplicacion/ServicioReservas.java", "conPermiso")));
    }
}
