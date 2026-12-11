package pe.edu.reservas.infraestructura;

import java.time.*;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.TransactionException;
import pe.edu.reservas.aplicacion.AlmacenOpiniones;
import pe.edu.reservas.aplicacion.ServicioReservas;
import pe.edu.reservas.aplicacion.ServicioOpiniones;
import pe.edu.reservas.dominio.InventarioReservas;
import pe.edu.reservas.sockets.Suscripciones;

/**
 * reservas.almacen elige donde viven inventario y opiniones.
 * - "memoria" (por defecto): una sola JVM, como en v0.3.0.
 * - "postgres": compartido por todas las instancias; lo activa el perfil "postgres"
 *   (beans en ConfigPostgres).
 */
@Configuration
public class Configuracion {
    static final String ALMACEN = "reservas.almacen";
    static final Set<String> ALMACENES = Set.of("memoria", "postgres");

    Configuracion(@Value("${" + ALMACEN + ":memoria}") String almacen, Environment entorno) {
        // Sin esto, un valor mal escrito solo diria "falta un bean de InventarioReservas".
        if (!ALMACENES.contains(almacen)) {
            throw new IllegalStateException(ALMACEN + "=" + almacen + " no es valido. Usa uno de: " + ALMACENES);
        }
        if (almacen.equals("postgres") && !entorno.acceptsProfiles(Profiles.of("postgres"))) {
            throw new IllegalStateException(ALMACEN + "=postgres necesita el perfil postgres "
                + "(SPRING_PROFILES_ACTIVE=postgres) para configurar la base de datos.");
        }
    }

    @Bean @ConditionalOnProperty(name = ALMACEN, havingValue = "memoria", matchIfMissing = true)
    AlmacenOpiniones opinionesEnMemoria() { return new OpinionesEnMemoria(); }

    @Bean @ConditionalOnProperty(name = ALMACEN, havingValue = "memoria", matchIfMissing = true)
    InventarioReservas inventarioEnMemoria(@Value("${reservas.retencion-segundos}") long segundos,
                                           Suscripciones suscripciones) {
        // Una sola JVM: cada cambio de asiento va directo a los clientes suscritos por socket.
        return new InventarioEnMemoria(Clock.system(ZoneId.of("America/Lima")), Duration.ofSeconds(segundos),
            suscripciones);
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
        private static final Logger LOG = LoggerFactory.getLogger(Expirador.class);
        private final InventarioReservas inventario;
        Expirador(InventarioReservas inventario) { this.inventario = inventario; }

        @Scheduled(fixedDelay = 1000)
        public void ejecutar() {
            try { inventario.expirar(); }
            catch (DataAccessException | TransactionException e) {
                // Base caida: se reintenta en el siguiente ciclo; las operaciones tambien vencen por su cuenta.
                LOG.warn("No se pudieron vencer retenciones: {}", e.getMostSpecificCause().getMessage());
            }
        }
    }
}
