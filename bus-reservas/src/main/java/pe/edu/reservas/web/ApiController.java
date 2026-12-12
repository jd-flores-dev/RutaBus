package pe.edu.reservas.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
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

    @Tag(name = "Servidor")
    @Operation(summary = "Saludo: qué instancia atendió, su arranque, el hilo y la versión")
    @GetMapping("/hola")
    public Map<String, Object> hola() {
        return Map.of("mensaje", "Servidor de reservas activo", "instancia", instancia, "idArranque", idArranque,
            "hilo", Thread.currentThread().getName(), "version", ReservasApplication.VERSION);
    }

    @Tag(name = "Servidor")
    @Operation(summary = "Ejercicio del semáforo: espera artificial de 2 s con a lo más 3 clientes a la vez")
    @GetMapping("/atender")
    public Map<String, Object> atender(@RequestParam(defaultValue = "Cliente") String cliente) {
        return servicio.demostrarAtencion(cliente.substring(0, Math.min(cliente.length(), 60)));
    }

    @Tag(name = "Viajes")
    @Operation(summary = "Catálogo de viajes de ejemplo")
    @GetMapping("/api/viajes")
    public List<Viaje> viajes() { return servicio.viajes(); }

    @Tag(name = "Empresas y opiniones")
    @Operation(summary = "Empresas con su valoración promedio")
    @GetMapping("/api/empresas")
    public List<Map<String, Object>> empresas() {
        return CatalogoViajes.EMPRESAS.stream().map(e -> {
            Valoraciones valoracion = opiniones.consultar(e.id());
            return Map.<String, Object>of("id", e.id(), "nombre", e.nombre(), "color", e.color(),
                "iniciales", e.iniciales(), "promedio", valoracion.promedio(), "opiniones", valoracion.total());
        }).toList();
    }

    @Tag(name = "Empresas y opiniones")
    @Operation(summary = "Opiniones de una empresa")
    @GetMapping("/api/empresas/{id}/opiniones")
    public Valoraciones opiniones(@PathVariable String id) { return opiniones.consultar(id); }

    @Tag(name = "Empresas y opiniones")
    @Operation(summary = "Crea o edita la opinión de este navegador (una por clienteId)")
    @PostMapping("/api/empresas/{id}/opiniones")
    public Valoraciones opinar(@PathVariable String id, @RequestBody SolicitudOpinion solicitud) {
        return opiniones.guardar(id, solicitud.clienteId(), solicitud.autor(), solicitud.estrellas(), solicitud.comentario());
    }

    @Tag(name = "Viajes")
    @Operation(summary = "Estado de cada asiento: DISPONIBLE, RETENIDO (con venceEn) o VENDIDO")
    @GetMapping("/api/viajes/{viajeId}/asientos")
    public List<VistaAsiento> asientos(@PathVariable String viajeId) { return servicio.asientos(viajeId); }

    @Tag(name = "Reservas")
    @Operation(summary = "Aparta un asiento (retención con vencimiento)",
        description = "Sección crítica: SELECT ... FOR UPDATE sobre el asiento e índice único parcial. "
            + "Si dos clientes piden el mismo asiento, uno recibe 201 y el otro 409.")
    @ApiResponse(responseCode = "201", description = "Asiento apartado; cabecera Location")
    @ApiResponse(responseCode = "409", description = "CONFLICTO: el asiento ya está apartado o vendido")
    @ApiResponse(responseCode = "503", description = "BD_NO_DISPONIBLE: la base de datos no responde")
    @PostMapping("/api/reservas")
    public ResponseEntity<Reserva> retener(@RequestBody SolicitudReserva solicitud) {
        Reserva reserva = servicio.retener(solicitud.viajeId(), solicitud.asiento(), solicitud.cliente());
        return ResponseEntity.created(URI.create("/api/reservas/" + reserva.id())).body(reserva);
    }

    @Tag(name = "Reservas")
    @Operation(summary = "Estado de una reserva: RETENIDA, CONFIRMADA, CANCELADA o EXPIRADA")
    @GetMapping("/api/reservas/{id}")
    public Reserva consultar(@PathVariable UUID id) { return servicio.consultar(id); }

    @Tag(name = "Reservas")
    @Operation(summary = "Confirma y paga (pago simulado, limitado por un semáforo)")
    @ApiResponse(responseCode = "200", description = "Reserva confirmada; su evento sale por el outbox")
    @ApiResponse(responseCode = "409", description = "CONFLICTO: la reserva venció o ya no está retenida")
    @ApiResponse(responseCode = "429", description = "SATURADO: no hubo permiso de pago a tiempo")
    @PostMapping("/api/reservas/{id}/confirmacion")
    public Reserva confirmar(@PathVariable UUID id) { return servicio.confirmar(id); }

    @Tag(name = "Reservas")
    @Operation(summary = "Libera el asiento de una reserva retenida")
    @DeleteMapping("/api/reservas/{id}")
    public Reserva cancelar(@PathVariable UUID id) { return servicio.cancelar(id); }

    @Tag(name = "Servidor")
    @Operation(summary = "Métricas de esta instancia (contadores y semáforo de pagos)")
    @GetMapping("/api/metricas")
    public Map<String, Object> metricas() { return servicio.metricas(); }
}
