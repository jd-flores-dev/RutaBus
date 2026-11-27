package pe.edu.reservas.dominio;

import java.util.List;
import java.util.UUID;
import pe.edu.reservas.dominio.Modelo.*;

/**
 * Contrato de operaciones atomicas. Una implementacion PostgreSQL debera mantener
 * estas mismas reglas mediante transacciones, sin depender de locks de una JVM.
 */
public interface InventarioReservas {
    List<Viaje> viajes();
    List<VistaAsiento> asientos(String viajeId);
    Reserva retener(String viajeId, int asiento, String cliente);
    Reserva consultar(UUID reservaId);
    Reserva confirmar(UUID reservaId);
    Reserva cancelar(UUID reservaId);
    void expirar();
}
