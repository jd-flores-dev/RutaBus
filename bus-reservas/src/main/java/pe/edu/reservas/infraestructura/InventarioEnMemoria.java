package pe.edu.reservas.infraestructura;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pe.edu.reservas.dominio.*;
import pe.edu.reservas.dominio.Modelo.*;
import static pe.edu.reservas.dominio.ErrorReserva.Tipo.*;

/**
 * Primer adaptador de persistencia: todo vive en UNA JVM y se pierde al reiniciar.
 * El mapa concurrente protege sus operaciones; el lock de cada asiento protege
 * la regla compuesta de comprobar disponibilidad y modificar la reserva.
 *
 * Cada cambio de estado de un asiento se avisa (CambioAsiento) DENTRO de su lock: asi los avisos
 * de un mismo asiento salen en el mismo orden que los cambios. El oyente no debe bloquearse
 * (el servidor de sockets solo encola el mensaje).
 */
public final class InventarioEnMemoria implements InventarioReservas {
    private static final Logger LOG = LoggerFactory.getLogger(InventarioEnMemoria.class);
    private static final class Asiento {
        // Todos los compradores del mismo viaje/asiento comparten este lock.
        final ReentrantLock lock = new ReentrantLock();
        UUID reservaActual;
    }

    private final Clock reloj;
    private final Duration retencion;
    private final List<Viaje> viajes;
    private final Map<String, List<Asiento>> inventario = new ConcurrentHashMap<>();
    private final Map<UUID, Reserva> reservas = new ConcurrentHashMap<>();
    private final Consumer<CambioAsiento> avisos;

    public InventarioEnMemoria(Clock reloj, Duration retencion) {
        this(reloj, retencion, cambio -> { });
    }

    public InventarioEnMemoria(Clock reloj, Duration retencion, Consumer<CambioAsiento> avisos) {
        if (retencion.isNegative() || retencion.isZero()) {
            throw new IllegalArgumentException("La retencion debe ser positiva.");
        }
        this.reloj = reloj;
        this.retencion = retencion;
        this.avisos = Objects.requireNonNull(avisos);
        viajes = CatalogoViajes.crear(reloj);
        for (Viaje viaje : viajes) {
            List<Asiento> lista = new ArrayList<>();
            for (int i = 0; i < viaje.capacidad(); i++) lista.add(new Asiento());
            inventario.put(viaje.id(), List.copyOf(lista));
        }
    }

    @Override public List<Viaje> viajes() { return viajes; }

    private Asiento asiento(String viajeId, int numero) {
        if (viajeId == null || viajeId.isBlank()) {
            throw new ErrorReserva(INVALIDO, "Indica el identificador del viaje.");
        }
        List<Asiento> lista = inventario.get(viajeId);
        if (lista == null) throw new ErrorReserva(NO_ENCONTRADO, "El viaje no existe.");
        if (numero < 1 || numero > lista.size()) {
            throw new ErrorReserva(INVALIDO, "El numero de asiento no es valido.");
        }
        return lista.get(numero - 1);
    }

    private Reserva reserva(UUID id) {
        Reserva resultado = reservas.get(id);
        if (resultado == null) throw new ErrorReserva(NO_ENCONTRADO, "La reserva no existe.");
        return resultado;
    }

    /** Solo se invoca con el lock del asiento adquirido. Un aviso que falla nunca deshace una venta. */
    private void avisar(String viajeId, int numero, EstadoAsiento estado, Instant venceEn) {
        try { avisos.accept(new CambioAsiento(viajeId, numero, estado, venceEn)); }
        catch (RuntimeException e) { LOG.warn("No se pudo avisar el cambio del asiento {}/{}: {}", viajeId, numero, e.toString()); }
    }

    /** Solo se invoca con el lock del asiento adquirido. */
    private void expirarSiCorresponde(Asiento asiento) {
        if (asiento.reservaActual == null) return;
        Reserva actual = reserva(asiento.reservaActual);
        if (actual.estado() == EstadoReserva.RETENIDA && !reloj.instant().isBefore(actual.venceEn())) {
            reservas.put(actual.id(), actual.conEstado(EstadoReserva.EXPIRADA));
            asiento.reservaActual = null;
            avisar(actual.viajeId(), actual.asiento(), EstadoAsiento.DISPONIBLE, null);
        }
    }

    @Override public List<VistaAsiento> asientos(String viajeId) {
        List<Asiento> lista = inventario.get(viajeId);
        if (lista == null) throw new ErrorReserva(NO_ENCONTRADO, "El viaje no existe.");
        List<VistaAsiento> resultado = new ArrayList<>();
        for (int i = 0; i < lista.size(); i++) {
            Asiento asiento = lista.get(i);
            asiento.lock.lock();
            try {
                expirarSiCorresponde(asiento);
                Reserva actual = asiento.reservaActual == null ? null : reserva(asiento.reservaActual);
                EstadoAsiento estado = actual == null ? EstadoAsiento.DISPONIBLE
                    : actual.estado() == EstadoReserva.CONFIRMADA ? EstadoAsiento.VENDIDO
                    : EstadoAsiento.RETENIDO;
                resultado.add(new VistaAsiento(i + 1, estado,
                    estado == EstadoAsiento.RETENIDO ? actual.venceEn() : null));
            } finally { asiento.lock.unlock(); }
        }
        // Es una vista por asiento; no pretende ser una instantanea global atomica.
        return List.copyOf(resultado);
    }

    @Override public Reserva retener(String viajeId, int numero, String cliente) {
        if (cliente == null || cliente.isBlank() || cliente.strip().length() > 60) {
            throw new ErrorReserva(INVALIDO, "Indica un nombre de 1 a 60 caracteres.");
        }
        Asiento asiento = asiento(viajeId, numero);
        asiento.lock.lock();
        try {
            // SECCION CRITICA: consultar + comprobar + crear + asignar.
            expirarSiCorresponde(asiento);
            if (asiento.reservaActual != null) {
                throw new ErrorReserva(CONFLICTO, "Otro comprador ya retuvo o compro ese asiento.");
            }
            Instant ahora = reloj.instant();
            Reserva nueva = new Reserva(UUID.randomUUID(), viajeId, numero, cliente.strip(),
                EstadoReserva.RETENIDA, ahora, ahora.plus(retencion));
            reservas.put(nueva.id(), nueva);
            asiento.reservaActual = nueva.id();
            avisar(viajeId, numero, EstadoAsiento.RETENIDO, nueva.venceEn());
            return nueva;
        } finally { asiento.lock.unlock(); }
    }

    @Override public Reserva consultar(UUID id) {
        Reserva anterior = reserva(id);
        Asiento asiento = asiento(anterior.viajeId(), anterior.asiento());
        asiento.lock.lock();
        try {
            expirarSiCorresponde(asiento);
            return reserva(id);
        } finally { asiento.lock.unlock(); }
    }

    @Override public Reserva confirmar(UUID id) {
        Reserva anterior = reserva(id);
        Asiento asiento = asiento(anterior.viajeId(), anterior.asiento());
        asiento.lock.lock();
        try {
            expirarSiCorresponde(asiento);
            Reserva actual = reserva(id);
            if (actual.estado() == EstadoReserva.CONFIRMADA) return actual;
            if (actual.estado() != EstadoReserva.RETENIDA || !id.equals(asiento.reservaActual)) {
                throw new ErrorReserva(CONFLICTO, "La retencion ya no esta vigente.");
            }
            Reserva confirmada = actual.conEstado(EstadoReserva.CONFIRMADA);
            reservas.put(id, confirmada);
            avisar(actual.viajeId(), actual.asiento(), EstadoAsiento.VENDIDO, null);
            return confirmada;
        } finally { asiento.lock.unlock(); }
    }

    @Override public Reserva cancelar(UUID id) {
        Reserva anterior = reserva(id);
        Asiento asiento = asiento(anterior.viajeId(), anterior.asiento());
        asiento.lock.lock();
        try {
            expirarSiCorresponde(asiento);
            Reserva actual = reserva(id);
            if (actual.estado() == EstadoReserva.CANCELADA) return actual;
            if (actual.estado() != EstadoReserva.RETENIDA || !id.equals(asiento.reservaActual)) {
                throw new ErrorReserva(CONFLICTO, "Solo se puede cancelar una retencion vigente.");
            }
            Reserva cancelada = actual.conEstado(EstadoReserva.CANCELADA);
            reservas.put(id, cancelada);
            asiento.reservaActual = null;
            avisar(actual.viajeId(), actual.asiento(), EstadoAsiento.DISPONIBLE, null);
            return cancelada;
        } finally { asiento.lock.unlock(); }
    }

    @Override public void expirar() {
        for (List<Asiento> lista : inventario.values()) {
            for (Asiento asiento : lista) {
                asiento.lock.lock();
                try { expirarSiCorresponde(asiento); }
                finally { asiento.lock.unlock(); }
            }
        }
    }
}
