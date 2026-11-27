package pe.edu.reservas.infraestructura;

import java.time.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import pe.edu.reservas.aplicacion.ServicioReservas;
import pe.edu.reservas.aplicacion.ServicioOpiniones;
import pe.edu.reservas.dominio.InventarioReservas;

@Configuration
public class Configuracion {
    @Bean ServicioOpiniones opiniones() {
        return new ServicioOpiniones(Clock.systemUTC());
    }
    @Bean InventarioReservas inventario(@Value("${reservas.retencion-segundos}") long segundos) {
        return new InventarioEnMemoria(Clock.system(ZoneId.of("America/Lima")), Duration.ofSeconds(segundos));
    }

    @Bean ServicioReservas servicioReservas(InventarioReservas inventario,
            @Value("${reservas.pagos-simultaneos}") int simultaneos,
            @Value("${reservas.demora-pago-ms}") long demoraMs) {
        return new ServicioReservas(inventario, simultaneos, Duration.ofMillis(demoraMs));
    }

    @Bean Expirador expirador(InventarioReservas inventario) { return new Expirador(inventario); }

    static final class Expirador {
        private final InventarioReservas inventario;
        Expirador(InventarioReservas inventario) { this.inventario = inventario; }
        @Scheduled(fixedDelay = 1000)
        public void ejecutar() { inventario.expirar(); }
    }
}
