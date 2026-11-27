package pe.edu.reservas.laboratorio;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import pe.edu.reservas.ReservasApplication;
import pe.edu.reservas.dominio.ErrorReserva;
import static pe.edu.reservas.dominio.ErrorReserva.Tipo.*;
import static pe.edu.reservas.laboratorio.ModeloLaboratorio.*;

/** Orquesta experimentos acotados. No recibe el inventario de la aplicacion. */
@Service
public final class ServicioLaboratorio {
    private final Semaphore ejecucion = new Semaphore(1);
    private static final List<Escenario> ESCENARIOS = List.of(
        new Escenario("reservas", "Doble reserva: antes y despues", "Race condition + ReentrantLock", "Comparar la doble aceptacion forzada con el inventario protegido."),
        new Escenario("deadlock", "Deadlock y correccion", "ThreadMXBean + tryLock(timeout)", "Detectar una espera circular real y probar el orden comun de locks."),
        new Escenario("pool", "Secuencial frente a pool", "ExecutorService + Future", "Comparar doce tareas con espera simulada, en secuencia y con tres trabajadores."),
        new Escenario("semaforo", "Diez clientes, tres puestos", "Semaphore(3)", "Atender diez clientes sin superar tres atenciones simultaneas."),
        new Escenario("embarque", "Embarque por etapas", "CyclicBarrier", "Coordinar identificacion, validacion y asignacion de tres pasajeros."),
        new Escenario("cola", "Cola de trabajo limitada", "Productor-Consumidor + BlockingQueue", "Procesar doce trabajos con dos consumidores y un buffer de capacidad tres.")
    );
    public Map<String, Object> estado() {
        return Map.of("version", ReservasApplication.VERSION, "ocupado", ejecucion.availablePermits() == 0, "escenarios", ESCENARIOS);
    }
    public Resultado ejecutar(String id) {
        Escenario escenario = ESCENARIOS.stream().filter(e -> e.id().equals(id)).findFirst()
            .orElseThrow(() -> new ErrorReserva(NO_ENCONTRADO, "La demostracion no existe."));
        if (!ejecucion.tryAcquire()) throw new ErrorReserva(SATURADO, "Hay otra demostracion en curso. Espera unos segundos.");
        BitacoraLaboratorio b = new BitacoraLaboratorio();
        try {
            Instant fecha = Instant.now();
            Datos datos = switch (id) {
                case "reservas" -> LaboratorioReservas.ejecutar(b);
                case "deadlock" -> LaboratorioDeadlock.ejecutar(b);
                case "pool" -> LaboratorioPool.ejecutar(b);
                case "semaforo" -> LaboratorioSemaforo.ejecutar(b);
                case "embarque" -> LaboratorioEmbarque.ejecutar(b);
                case "cola" -> LaboratorioCola.ejecutar(b);
                default -> throw new IllegalStateException();
            };
            return new Resultado(ReservasApplication.VERSION, UUID.randomUUID(), fecha, id, escenario.titulo(),
                escenario.mecanismo(), datos.correcto(), datos.resumen(), b.transcurridoMs(),
                Map.copyOf(datos.metricas()), b.eventos(), List.copyOf(datos.codigo()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ErrorReserva(INTERRUMPIDO, "La demostracion fue interrumpida y sus trabajadores se detuvieron.");
        } catch (Exception e) {
            LoggerFactory.getLogger(ServicioLaboratorio.class).warn("Fallo del laboratorio: {}", id, e);
            throw new ErrorReserva(INTERRUMPIDO, "No se pudo completar la demostracion. Revisa la consola del servidor.");
        } finally { ejecucion.release(); }
    }
}
