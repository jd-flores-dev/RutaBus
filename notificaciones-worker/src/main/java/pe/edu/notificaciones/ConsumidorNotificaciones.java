package pe.edu.notificaciones;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Recibe ReservaConfirmada de la cola de notificaciones.
 * - Termina bien -> ack (el mensaje sale de la cola).
 * - MensajeInvalidoException -> sin reintentos, a la DLQ.
 * - Otro error (p. ej. la base no responde) -> reintentos con espera; si se agotan, a la DLQ.
 */
@Component
public class ConsumidorNotificaciones {
    private final ServicioNotificaciones servicio;
    private final ObjectMapper json;

    public ConsumidorNotificaciones(ServicioNotificaciones servicio, ObjectMapper json) {
        this.servicio = servicio;
        this.json = json;
    }

    @RabbitListener(id = "notificaciones", queues = ConfigRabbit.COLA_NOTIFICACIONES)
    public void recibir(Message mensaje) {
        EventoReservaConfirmada evento;
        try {
            evento = json.readValue(mensaje.getBody(), EventoReservaConfirmada.class);
        } catch (IOException e) {
            throw new MensajeInvalidoException("El cuerpo no es un evento JSON valido: " + e.getMessage(), e);
        }
        evento.validar(mensaje.getMessageProperties().getMessageId());
        servicio.procesar(evento);
    }
}
