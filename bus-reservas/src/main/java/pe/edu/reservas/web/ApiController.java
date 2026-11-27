package pe.edu.reservas.web;

import java.net.URI;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pe.edu.reservas.aplicacion.ServicioReservas;
import pe.edu.reservas.aplicacion.ServicioOpiniones;
import pe.edu.reservas.infraestructura.CatalogoViajes;
import pe.edu.reservas.dominio.Modelo.*;
import pe.edu.reservas.ReservasApplication;

@RestController
public class ApiController {
    public record SolicitudReserva(String viajeId, int asiento, String cliente) {}
    public record SolicitudOpinion(UUID clienteId, String autor, int estrellas, String comentario) {}
    private final ServicioReservas servicio;
    private final ServicioOpiniones opiniones;
    /** Cambia en cada arranque de la JVM: distingue un reinicio de la misma instancia. */
    private final UUID idArranque = UUID.randomUUID();
    private final String instancia;

    public ApiController(ServicioReservas servicio, ServicioOpiniones opiniones,
                         @Value("${reservas.instancia}") String instancia) {
        this.servicio = servicio;
        this.opiniones = opiniones;
        this.instancia = instancia;
    }

    @GetMapping("/hola")
    public Map<String, Object> hola() {
        return Map.of("mensaje", "Servidor de reservas activo", "instancia", instancia, "idArranque", idArranque,
            "hilo", Thread.currentThread().getName(), "version", ReservasApplication.VERSION);
    }

    @GetMapping("/atender")
    public Map<String, Object> atender(@RequestParam(defaultValue = "Cliente") String cliente) {
        return servicio.demostrarAtencion(cliente.substring(0, Math.min(cliente.length(), 60)));
    }

    @GetMapping("/api/viajes")
    public List<Viaje> viajes() { return servicio.viajes(); }

    @GetMapping("/api/empresas")
    public List<Map<String, Object>> empresas() {
        return CatalogoViajes.EMPRESAS.stream().map(e -> {
            Valoraciones valoracion = opiniones.consultar(e.id());
            return Map.<String, Object>of("id", e.id(), "nombre", e.nombre(), "color", e.color(),
                "iniciales", e.iniciales(), "promedio", valoracion.promedio(), "opiniones", valoracion.total());
        }).toList();
    }

    @GetMapping("/api/empresas/{id}/opiniones")
    public Valoraciones opiniones(@PathVariable String id) { return opiniones.consultar(id); }

    @PostMapping("/api/empresas/{id}/opiniones")
    public Valoraciones opinar(@PathVariable String id, @RequestBody SolicitudOpinion solicitud) {
        return opiniones.guardar(id, solicitud.clienteId(), solicitud.autor(), solicitud.estrellas(), solicitud.comentario());
    }

    @GetMapping("/api/viajes/{viajeId}/asientos")
    public List<VistaAsiento> asientos(@PathVariable String viajeId) { return servicio.asientos(viajeId); }

    @PostMapping("/api/reservas")
    public ResponseEntity<Reserva> retener(@RequestBody SolicitudReserva solicitud) {
        Reserva reserva = servicio.retener(solicitud.viajeId(), solicitud.asiento(), solicitud.cliente());
        return ResponseEntity.created(URI.create("/api/reservas/" + reserva.id())).body(reserva);
    }

    @GetMapping("/api/reservas/{id}")
    public Reserva consultar(@PathVariable UUID id) { return servicio.consultar(id); }

    @PostMapping("/api/reservas/{id}/confirmacion")
    public Reserva confirmar(@PathVariable UUID id) { return servicio.confirmar(id); }

    @DeleteMapping("/api/reservas/{id}")
    public Reserva cancelar(@PathVariable UUID id) { return servicio.cancelar(id); }

    @GetMapping("/api/metricas")
    public Map<String, Object> metricas() { return servicio.metricas(); }
}
