package pe.edu.reservas.laboratorio;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import pe.edu.reservas.dominio.ErrorReserva;
import pe.edu.reservas.laboratorio.ModeloLaboratorio.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class LaboratorioTest {
    private final ServicioLaboratorio laboratorio = new ServicioLaboratorio();

    @Test void reproduceDobleAceptacionYSuCorreccion() {
        Resultado r = laboratorio.ejecutar("reservas");
        assertTrue(r.correcto());
        assertEquals(2, r.metricas().get("aceptadasVulnerable"));
        assertEquals(1, r.metricas().get("aceptadasProtegida"));
        assertEquals(1, r.metricas().get("conflictosProtegida"));
        long ultimaLectura = r.eventos().stream().filter(e -> e.accion().equals("LECTURA_LIBRE")).mapToLong(Evento::orden).max().orElseThrow();
        long primeraAceptacion = r.eventos().stream().filter(e -> e.accion().equals("DOBLE_ACEPTACION")).mapToLong(Evento::orden).min().orElseThrow();
        assertTrue(ultimaLectura < primeraAceptacion, "Ambos deben leer libre antes de aceptar.");
    }

    @Test void detectaElCicloRealYNoDejaHilosBloqueadosAlRepetir() {
        Resultado anterior = null;
        for (int i = 0; i < 2; i++) {
            Resultado r = laboratorio.ejecutar("deadlock");
            assertTrue(r.correcto());
            assertEquals(true, r.metricas().get("deadlockDetectado"));
            assertEquals(2, r.metricas().get("hilosEnCiclo"));
            assertEquals(true, r.metricas().get("hilosLiberados"));
            assertEquals(2, r.metricas().get("operacionesCorregidas"));
            assertEquals(2, r.eventos().stream().filter(e -> e.accion().equals("DEADLOCK_DETECTADO")).count());
            if (anterior != null) assertNotEquals(anterior.id(), r.id());
            anterior = r;
            assertFalse(hayTrabajadoresVivos());
        }
    }

    @Test void comparaLaMismaCargaSinExigirUnaAceleracionPredeterminada() {
        Resultado r = laboratorio.ejecutar("pool");
        assertTrue(r.correcto());
        assertEquals(12, r.metricas().get("tareasPorModo"));
        for (int fase = 1; fase <= 2; fase++) {
            final int f = fase;
            assertEquals(12, r.eventos().stream().filter(e -> e.fase() == f && e.accion().equals("FIN_TAREA")).count());
        }
        assertTrue((Double) r.metricas().get("secuencialMs") > 0);
        assertTrue((Double) r.metricas().get("concurrenteMs") > 0);
        assertTrue((Integer) r.metricas().get("picoConcurrente") <= 3);
    }

    @Test void atiendeDiezClientesSinExcederTresYDevuelveLosPermisos() {
        Resultado r = laboratorio.ejecutar("semaforo");
        assertTrue(r.correcto());
        assertEquals(10, r.metricas().get("atendidos"));
        assertEquals(3, r.metricas().get("permisosAlFinal"));
        assertTrue((Integer) r.metricas().get("picoActivo") <= 3);
        assertEquals(10, r.eventos().stream().filter(e -> e.accion().equals("FIN_ATENCION")).map(Evento::detalle).distinct().count());
    }

    @Test void ningunPasajeroAvanzaAntesDeAbrirseLaBarreraAnterior() {
        Resultado r = laboratorio.ejecutar("embarque");
        assertTrue(r.correcto());
        assertEquals(9, r.metricas().get("validaciones"));
        for (int fase = 1; fase <= 3; fase++) {
            final int f = fase;
            long apertura = r.eventos().stream().filter(e -> e.fase() == f && e.accion().equals("BARRERA_ABIERTA")).mapToLong(Evento::orden).findFirst().orElseThrow();
            var finales = r.eventos().stream().filter(e -> e.fase() == f && e.accion().equals("FIN_ETAPA")).toList();
            assertEquals(3, finales.size());
            assertTrue(finales.stream().allMatch(e -> e.orden() < apertura));
            if (fase < 3) assertTrue(r.eventos().stream().filter(e -> e.fase() == f + 1 && e.accion().equals("INICIO_ETAPA")).allMatch(e -> e.orden() > apertura));
        }
    }

    @Test void laColaLimitadaProcesaTodosLosTrabajosUnaSolaVez() {
        Resultado r = laboratorio.ejecutar("cola");
        assertTrue(r.correcto());
        assertEquals(12, r.metricas().get("procesadas"));
        assertEquals(3, r.metricas().get("picoColaObservado"));
        assertEquals(0, r.metricas().get("pendientesAlFinal"));
        assertEquals(12, r.eventos().stream().filter(e -> e.accion().equals("PROCESADA")).map(Evento::detalle).distinct().count());
    }

    @Test void rechazaExperimentosSimultaneosYVuelveAQuedarDisponible() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Resultado> primero = pool.submit(() -> laboratorio.ejecutar("pool"));
            long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (!(Boolean) laboratorio.estado().get("ocupado") && System.nanoTime() < limite) Thread.sleep(5);
            assertEquals(true, laboratorio.estado().get("ocupado"));
            ErrorReserva e = assertThrows(ErrorReserva.class, () -> laboratorio.ejecutar("semaforo"));
            assertEquals(ErrorReserva.Tipo.SATURADO, e.tipo());
            assertTrue(primero.get(6, TimeUnit.SECONDS).correcto());
            assertEquals(false, laboratorio.estado().get("ocupado"));
        } finally { pool.shutdownNow(); }
    }

    @Test void unaInterrupcionLimpiaLosTrabajadoresYPermiteOtraEjecucion() {
        try {
            Thread.currentThread().interrupt();
            ErrorReserva e = assertThrows(ErrorReserva.class, () -> laboratorio.ejecutar("semaforo"));
            assertEquals(ErrorReserva.Tipo.INTERRUMPIDO, e.tipo());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
        assertFalse(hayTrabajadoresVivos());
        assertTrue(laboratorio.ejecutar("embarque").correcto());
    }

    @Test void unNombreDesconocidoNoOcupaElLaboratorio() {
        ErrorReserva e = assertThrows(ErrorReserva.class, () -> laboratorio.ejecutar("inexistente"));
        assertEquals(ErrorReserva.Tipo.NO_ENCONTRADO, e.tipo());
        assertEquals(false, laboratorio.estado().get("ocupado"));
    }

    private static boolean hayTrabajadoresVivos() {
        return Thread.getAllStackTraces().keySet().stream().anyMatch(h -> h.isAlive() && h.getName().startsWith("rutabus-lab-"));
    }
}
