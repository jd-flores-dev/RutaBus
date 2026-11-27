package pe.edu.notificaciones;

import java.util.Map;
import org.springframework.amqp.core.*;
import org.springframework.boot.autoconfigure.amqp.RabbitRetryTemplateCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.policy.SimpleRetryPolicy;

/**
 * Topologia de RabbitMQ. Es el contrato con bus-reservas (su ConfigRabbit declara lo mismo,
 * con los mismos argumentos): quien arranque primero la crea y el otro la encuentra igual.
 */
@Configuration
public class ConfigRabbit {
    public static final String EXCHANGE = "rutabus.eventos";
    public static final String RUTA_CONFIRMADA = "reserva.confirmada";
    public static final String COLA_NOTIFICACIONES = "notificaciones.reserva-confirmada";
    public static final String EXCHANGE_ERRORES = "rutabus.eventos.dlx";
    public static final String COLA_ERRORES = "notificaciones.reserva-confirmada.dlq";

    @Bean Declarables topologiaRutaBus() {
        TopicExchange eventos = ExchangeBuilder.topicExchange(EXCHANGE).durable(true).build();
        DirectExchange errores = ExchangeBuilder.directExchange(EXCHANGE_ERRORES).durable(true).build();
        Queue notificaciones = QueueBuilder.durable(COLA_NOTIFICACIONES)
            .withArguments(Map.of("x-dead-letter-exchange", EXCHANGE_ERRORES,
                                  "x-dead-letter-routing-key", COLA_ERRORES))
            .build();
        Queue colaErrores = QueueBuilder.durable(COLA_ERRORES).build();
        return new Declarables(eventos, errores, notificaciones, colaErrores,
            BindingBuilder.bind(notificaciones).to(eventos).with(RUTA_CONFIRMADA),
            BindingBuilder.bind(colaErrores).to(errores).with(COLA_ERRORES));
    }

    /**
     * Los reintentos son para fallos transitorios. Un mensaje invalido no mejora con el tiempo:
     * no se reintenta y pasa de inmediato a la DLQ (se busca la causa dentro de la excepcion).
     */
    @Bean RabbitRetryTemplateCustomizer sinReintentosParaMensajesInvalidos(
            org.springframework.boot.autoconfigure.amqp.RabbitProperties propiedades) {
        int intentos = propiedades.getListener().getSimple().getRetry().getMaxAttempts();
        return (destino, plantilla) -> {
            if (destino == RabbitRetryTemplateCustomizer.Target.LISTENER) {
                plantilla.setRetryPolicy(new SimpleRetryPolicy(intentos,
                    Map.of(MensajeInvalidoException.class, false), true, true));
            }
        };
    }
}
