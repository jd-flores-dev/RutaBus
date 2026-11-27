package pe.edu.notificaciones;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Contrato del evento que publica bus-reservas (payload armado en InventarioPostgres).
 * Campos desconocidos se ignoran: una version nueva del productor no rompe al consumidor.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EventoReservaConfirmada(int version, UUID eventoId, String tipo, UUID reservaId, String cliente,
                                      String viajeId, Integer asiento, String destino, String empresaId,
                                      String fecha, String salida, BigDecimal precio, String confirmadaEn) {

    /** Comprueba lo minimo para notificar; si falta algo, el mensaje es invalido. */
    void validar(String messageId) {
        if (version != 1) throw new MensajeInvalidoException("Version de evento no soportada: " + version);
        if (!"ReservaConfirmada".equals(tipo)) throw new MensajeInvalidoException("Tipo inesperado: " + tipo);
        if (eventoId == null || reservaId == null || cliente == null || cliente.isBlank()
                || viajeId == null || asiento == null || destino == null) {
            throw new MensajeInvalidoException("Faltan campos obligatorios en el evento.");
        }
        if (messageId == null || !messageId.equals(eventoId.toString())) {
            throw new MensajeInvalidoException("messageId (" + messageId + ") no coincide con eventoId (" + eventoId + ").");
        }
    }

    String textoNotificacion() {
        return String.format("Hola %s: tu pasaje Lima -> %s del %s a las %s, asiento %d (viaje %s), quedo confirmado. "
                + "Total S/ %s. Codigo de reserva: %s.",
            cliente, destino, fecha, salida, asiento, viajeId, precio, reservaId);
    }
}
