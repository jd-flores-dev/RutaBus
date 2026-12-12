package pe.edu.reservas.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RegistroActividad extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(RegistroActividad.class);
    public record Evento(long id, Instant fecha, String metodo, String ruta, int estado, String hilo, long ms) {}
    private final ConcurrentLinkedDeque<Evento> eventos = new ConcurrentLinkedDeque<>();
    private final AtomicLong secuencia = new AtomicLong();
    private final String instancia;

    RegistroActividad(@Value("${reservas.instancia}") String instancia) { this.instancia = instancia; }

    @Override protected void doFilterInternal(HttpServletRequest solicitud, HttpServletResponse respuesta,
            FilterChain cadena) throws ServletException, IOException {
        long inicio = System.nanoTime();
        // Antes de la cadena: la cabecera queda incluso si la respuesta se confirma pronto.
        // Permite ver, detras de Nginx, que instancia atendio cada solicitud.
        respuesta.setHeader("X-Instancia", instancia);
        try { cadena.doFilter(solicitud, respuesta); }
        finally {
            String ruta = solicitud.getRequestURI();
            if (!solicitud.getMethod().equals("GET") || ruta.equals("/hola") || ruta.equals("/atender")) {
                Evento evento = new Evento(secuencia.incrementAndGet(), Instant.now(), solicitud.getMethod(),
                    ruta, respuesta.getStatus(), Thread.currentThread().getName(),
                    (System.nanoTime() - inicio) / 1_000_000);
                eventos.addLast(evento);
                while (eventos.size() > 80) eventos.pollFirst();
                LOG.info("{} {} -> {} | hilo={} | {} ms", evento.metodo(), evento.ruta(),
                    evento.estado(), evento.hilo(), evento.ms());
            }
        }
    }

    public List<Evento> ultimos() {
        List<Evento> copia = new ArrayList<>(eventos);
        copia.sort(Comparator.comparingLong(Evento::id).reversed());
        return List.copyOf(copia);
    }

    @RestController
    @Tag(name = "Servidor")
    static class ActividadController {
        private final RegistroActividad registro;
        ActividadController(RegistroActividad registro) { this.registro = registro; }
        @Operation(summary = "Últimas operaciones que cambian datos y pruebas de conectividad de esta instancia")
        @GetMapping("/api/actividad") public List<Evento> actividad() { return registro.ultimos(); }
    }
}
