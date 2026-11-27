package pe.edu.reservas.laboratorio;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static pe.edu.reservas.laboratorio.ModeloLaboratorio.*;

final class LaboratorioEmbarque {
    static Datos ejecutar(BitacoraLaboratorio b) throws Exception {
        String[] etapas = {"Identificacion", "Validacion de reserva", "Asignacion de asiento"};
        String[] pasajeros = {"Ana", "Luis", "Carla"};
        AtomicInteger ciclos = new AtomicInteger(), validaciones = new AtomicInteger();
        CyclicBarrier barrera = new CyclicBarrier(3, () -> {
            int fase = ciclos.incrementAndGet();
            b.registrar("BARRERA_ABIERTA", "Todos terminaron: " + etapas[fase - 1], fase);
        });
        try (Trabajadores hilos = new Trabajadores("embarque", 3)) {
            List<Future<Boolean>> tareas = new ArrayList<>();
            for (int i = 0; i < pasajeros.length; i++) {
                final int pasajero = i;
                tareas.add(hilos.enviar(() -> {
                    for (int fase = 1; fase <= etapas.length; fase++) {
                        b.registrar("INICIO_ETAPA", pasajeros[pasajero] + ": " + etapas[fase - 1], fase);
                        Thread.sleep(15L * (pasajero + 1));
                        validaciones.incrementAndGet();
                        b.registrar("FIN_ETAPA", pasajeros[pasajero] + " espera a sus companeros.", fase);
                        barrera.await(3, TimeUnit.SECONDS);
                    }
                    return true;
                }));
            }
            Trabajadores.esperar(tareas);
        }
        return new Datos(ciclos.get() == 3 && validaciones.get() == 9,
            "Lote simulado de tres pasajeros y tres etapas. Nadie inicia una etapa hasta que todos completan la anterior. La misma CyclicBarrier se reutiliza tres veces.",
            Map.of("pasajeros", 3, "etapas", 3, "validaciones", validaciones.get(), "barrerasAbiertas", ciclos.get()),
            List.of(new Fuente("src/main/java/pe/edu/reservas/laboratorio/LaboratorioEmbarque.java", "CyclicBarrier / barrera.await")));
    }
}
