package pe.edu.reservas.laboratorio;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Respuestas inmutables del laboratorio. No contienen reservas de viajeros. */
public final class ModeloLaboratorio {
    private ModeloLaboratorio() {}
    public record Escenario(String id, String titulo, String mecanismo, String objetivo) {}
    public record Fuente(String archivo, String buscar) {}
    public record Evento(long orden, double ms, String hilo, String accion, String detalle, int fase) {}
    public record Datos(boolean correcto, String resumen, Map<String, Object> metricas, List<Fuente> codigo) {}
    public record Resultado(String version, UUID id, Instant fecha, String escenario, String titulo,
            String mecanismo, boolean correcto, String resumen, double duracionMs,
            Map<String, Object> metricas, List<Evento> eventos, List<Fuente> codigo) {}
}
