package pe.edu.rutabus.cliente.modelo;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;

/** Una reserva propia (respuesta de RETENER, CONFIRMAR, CANCELAR o CONSULTAR). */
public record Reserva(UUID id, String viajeId, int asiento, String cliente, String estado, Instant venceEn) {

    public static Reserva desde(JsonNode n) {
        String vence = n.path("venceEn").asText(null);
        return new Reserva(UUID.fromString(n.path("id").asText()), n.path("viajeId").asText(),
            n.path("asiento").asInt(), n.path("cliente").asText(), n.path("estado").asText(),
            vence == null ? null : Instant.parse(vence));
    }

    public boolean retenida() { return "RETENIDA".equals(estado); }
    public boolean confirmada() { return "CONFIRMADA".equals(estado); }

    /** Codigo corto para mostrar (primeros 8 caracteres del UUID). */
    public String codigoCorto() { return id.toString().substring(0, 8).toUpperCase(); }
}
