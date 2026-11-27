package pe.edu.reservas.infraestructura;

import java.time.*;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import pe.edu.reservas.aplicacion.AlmacenOpiniones;
import pe.edu.reservas.aplicacion.ServicioReservas;
import pe.edu.reservas.aplicacion.ServicioOpiniones;
import pe.edu.reservas.dominio.InventarioReservas;

/**
 * reservas.almacen elige donde viven inventario y opiniones.
 * "memoria" (por defecto): una sola JVM, como en v0.3.0. Los adaptadores de
 * otros almacenes se registran con el mismo interruptor y otro valor.
 */
@Configuration
public class Configuracion {
    static final String ALMACEN = "reservas.almacen";
    static final Set<String> ALMACENES = Set.of("memoria");

    Configuracion(@Value("${" + ALMACEN + ":memoria}") String almacen) {
        // Sin esto, un valor mal escrito solo diria "falta un bean de InventarioReservas".
        if (!ALMACENES.contains(almacen)) {
            throw new IllegalStateException(ALMACEN + "=" + almacen + " no es valido. Usa uno de: " + ALMACENES);
        }
    }

    @Bean @ConditionalOnProperty(name = ALMACEN, havingValue = "memoria", matchIfMissing = true)
    AlmacenOpiniones opinionesEnMemoria() { return new OpinionesEnMemoria(); }

    @Bean @ConditionalOnProperty(name = ALMACEN, havingValue = "memoria", matchIfMissing = true)
    InventarioReservas inventarioEnMemoria(@Value("${reservas.retencion-segundos}") long segundos) {
        return new InventarioEnMemoria(Clock.system(ZoneId.of("America/Lima")), Duration.ofSeconds(segundos));
    }

    @Bean ServicioOpiniones opiniones(AlmacenOpiniones almacen) {
        return new ServicioOpiniones(Clock.systemUTC(), almacen);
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
