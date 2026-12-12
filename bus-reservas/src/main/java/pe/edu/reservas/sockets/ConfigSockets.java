package pe.edu.reservas.sockets;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pe.edu.reservas.aplicacion.ServicioReservas;

/**
 * Servidor de sockets TCP (reservas.sockets.*). Funciona en los dos modos:
 * - memoria: una sola JVM; los avisos van del inventario a Suscripciones directamente.
 * - postgres: los avisos de todas las instancias llegan por EscuchaPostgres (LISTEN/NOTIFY).
 */
@Configuration
public class ConfigSockets {
    @Bean MensajesSockets mensajesSockets(ObjectMapper json) { return new MensajesSockets(json); }

    @Bean Suscripciones suscripciones(MensajesSockets mensajes) { return new Suscripciones(mensajes); }

    @Bean ProtocoloSockets protocoloSockets(ServicioReservas servicio, Suscripciones suscripciones,
            MensajesSockets mensajes, @Value("${reservas.instancia}") String instancia) {
        return new ProtocoloSockets(servicio, suscripciones, mensajes, instancia);
    }

    @Bean @ConditionalOnProperty(name = "reservas.sockets.habilitado", havingValue = "true", matchIfMissing = true)
    ServidorSockets servidorSockets(ProtocoloSockets protocolo, Suscripciones suscripciones, MensajesSockets mensajes,
            @Value("${reservas.sockets.direccion}") String direccion,
            @Value("${reservas.sockets.puerto}") int puerto,
            @Value("${reservas.sockets.max-conexiones}") int maxConexiones,
            @Value("${reservas.sockets.cola-salida}") int colaSalida,
            @Value("${reservas.sockets.intervalo-ping-ms}") long pingMs,
            @Value("${reservas.sockets.timeout-lectura-ms}") long timeoutMs,
            @Value("${reservas.sockets.largo-maximo-linea}") int largoMaximo) {
        return new ServidorSockets(new ServidorSockets.Opciones(direccion, puerto, maxConexiones, colaSalida,
            Duration.ofMillis(pingMs), Duration.ofMillis(timeoutMs), largoMaximo), protocolo, suscripciones, mensajes);
    }
}
