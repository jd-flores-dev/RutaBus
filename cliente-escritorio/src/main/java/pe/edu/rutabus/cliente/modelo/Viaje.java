package pe.edu.rutabus.cliente.modelo;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;

/** Un viaje del catalogo, tal como lo envia el servidor (comando VIAJES). */
public record Viaje(String id, String origen, String destino, String fecha, String salida, String llegada,
                    BigDecimal precio, int capacidad, int columnas, String empresa, String servicio) {

    public static Viaje desde(JsonNode n) {
        return new Viaje(n.path("id").asText(), n.path("origen").asText(), n.path("destino").asText(),
            n.path("fecha").asText(), recortar(n.path("salida").asText()), n.path("llegada").asText(),
            n.path("precio").decimalValue(), n.path("capacidad").asInt(), Math.max(1, n.path("columnas").asInt(4)),
            n.path("empresa").asText(), n.path("servicio").asText());
    }

    /** "09:00:00" -> "09:00". */
    private static String recortar(String hora) { return hora.length() >= 5 ? hora.substring(0, 5) : hora; }

    /** "2026-12-12T14:00:00" -> "12/12 14:00". */
    public String llegadaCorta() {
        if (llegada.length() < 16) return llegada;
        return llegada.substring(8, 10) + "/" + llegada.substring(5, 7) + " " + llegada.substring(11, 16);
    }
}
