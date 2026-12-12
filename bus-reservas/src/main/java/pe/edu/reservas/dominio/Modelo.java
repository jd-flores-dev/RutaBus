package pe.edu.reservas.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Datos inmutables: una respuesta HTTP nunca expone el estado mutable interno. */
public final class Modelo {
    private Modelo() {}

    public enum EstadoAsiento { DISPONIBLE, RETENIDO, VENDIDO }
    public enum EstadoReserva { RETENIDA, CONFIRMADA, CANCELADA, EXPIRADA }

    public record Parada(String nombre, int x, int y) {}

    public record Viaje(String id, String origen, String destino, LocalDate fecha,
                        LocalTime salida, BigDecimal precio, int capacidad,
                        String empresaId, String empresa, String servicio,
                        int columnas, int duracionMinutos, LocalDateTime llegada,
                        List<String> comodidades, List<Parada> recorrido) {}

    public record Empresa(String id, String nombre, String color, String iniciales) {}
    public record Opinion(UUID id, String autor, int estrellas, String comentario, Instant fecha) {}
    public record Valoraciones(double promedio, int total, Map<Integer, Integer> distribucion,
                               List<Opinion> opiniones) {}

    public record VistaAsiento(int numero, EstadoAsiento estado, Instant venceEn) {}

    /**
     * Un asiento cambio de estado (retener, confirmar, cancelar o vencer). Se avisa en vivo a los
     * clientes suscritos al viaje; no lleva el nombre del pasajero ni el id de la reserva.
     */
    public record CambioAsiento(String viajeId, int asiento, EstadoAsiento estado, Instant venceEn) {}

    public record Reserva(UUID id, String viajeId, int asiento, String cliente,
                          EstadoReserva estado, Instant creadaEn, Instant venceEn) {
        public Reserva conEstado(EstadoReserva nuevoEstado) {
            return new Reserva(id, viajeId, asiento, cliente, nuevoEstado, creadaEn, venceEn);
        }
    }
}
