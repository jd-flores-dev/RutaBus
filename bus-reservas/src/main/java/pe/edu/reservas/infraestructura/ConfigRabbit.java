package pe.edu.reservas.infraestructura;

import java.util.Map;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Mensajeria con RabbitMQ (perfil postgres y reservas.publicador.habilitado=true).
 *
 * Topologia, la misma que declara notificaciones-worker (contrato entre ambos):
 *
 *   rutabus.eventos (topic) --reserva.confirmada--> notificaciones.reserva-confirmada
 *                                                          | mensaje rechazado tras reintentos
 *   rutabus.eventos.dlx (direct) <-------------------------+
 *        --notificaciones.reserva-confirmada.dlq--> notificaciones.reserva-confirmada.dlq
 *
 * El publicador tambien declara la cola: los eventos esperan en RabbitMQ aunque el worker
 * aun no haya arrancado. Todo es durable y los mensajes son persistentes.
 */
@Configuration
@Profile("postgres")
@ConditionalOnProperty(name = "reservas.publicador.habilitado", havingValue = "true")
public class ConfigRabbit {
    public static final String EXCHANGE = "rutabus.eventos";
    public static final String RUTA_CONFIRMADA = "reserva.confirmada";
    public static final String COLA_NOTIFICACIONES = "notificaciones.reserva-confirmada";
    public static final String EXCHANGE_ERRORES = "rutabus.eventos.dlx";
    public static final String COLA_ERRORES = "notificaciones.reserva-confirmada.dlq";

    /** Topologia completa; tambien la usan las pruebas. */
    public static Declarables topologia() {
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

    /** RabbitAdmin (autoconfigurado) las declara al conectar, y otra vez tras cada reconexion. */
    @Bean Declarables topologiaRutaBus() { return topologia(); }

    @Bean PublicadorOutbox publicadorOutbox(JdbcTemplate jdbc, PlatformTransactionManager transacciones,
            RabbitTemplate rabbit, @Value("${reservas.instancia}") String instancia) {
        return new PublicadorOutbox(jdbc, transacciones, rabbit, instancia);
    }
}
