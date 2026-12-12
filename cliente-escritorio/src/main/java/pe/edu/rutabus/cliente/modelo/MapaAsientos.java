package pe.edu.rutabus.cliente.modelo;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Arrays;

/**
 * Estado de los asientos del viaje que se esta mirando.
 *
 * Confinamiento: solo lo toca el hilo de Swing (los avisos del socket llegan aqui por
 * SwingUtilities.invokeLater). Por eso no necesita locks.
 *
 * Cada aviso trae el estado COMPLETO de un asiento: aplicar el mismo aviso dos veces, o uno que
 * ya venia incluido en la foto inicial, deja el mismo resultado.
 */
public final class MapaAsientos {
    private final String viajeId;
    private final String[] estados;   // DISPONIBLE, RETENIDO o VENDIDO; indice = numero - 1
    private final Instant[] vencen;

    public MapaAsientos(String viajeId, int capacidad) {
        this.viajeId = viajeId;
        estados = new String[capacidad];
        vencen = new Instant[capacidad];
        Arrays.fill(estados, "DISPONIBLE");
    }

    /** La foto completa que trae SUSCRIBIR (o ASIENTOS): [{"numero":1,"estado":"...","venceEn":...}, ...]. */
    public static MapaAsientos desde(String viajeId, JsonNode asientos) {
        MapaAsientos mapa = new MapaAsientos(viajeId, asientos.size());
        for (JsonNode a : asientos) {
            String vence = a.path("venceEn").asText(null);
            mapa.aplicar(viajeId, a.path("numero").asInt(), a.path("estado").asText(),
                vence == null ? null : Instant.parse(vence));
        }
        return mapa;
    }

    /** Aplica un ASIENTO_CAMBIO. Devuelve false si era de otro viaje o de un asiento que no existe. */
    public boolean aplicar(String viaje, int numero, String estado, Instant venceEn) {
        if (!viajeId.equals(viaje) || numero < 1 || numero > estados.length) return false;
        estados[numero - 1] = estado;
        vencen[numero - 1] = venceEn;
        return true;
    }

    public String viajeId() { return viajeId; }
    public int capacidad() { return estados.length; }
    public String estado(int numero) { return estados[numero - 1]; }
    public Instant venceEn(int numero) { return vencen[numero - 1]; }

    public long disponibles() { return Arrays.stream(estados).filter("DISPONIBLE"::equals).count(); }

    /** Lo que se dibuja: combina el estado del servidor con la seleccion y la reserva propia. */
    public EstadoVisible visible(int numero, Integer seleccionado, Reserva propia) {
        String estado = estado(numero);
        if ("VENDIDO".equals(estado)) return EstadoVisible.VENDIDO;
        if ("RETENIDO".equals(estado)) {
            boolean mia = propia != null && propia.retenida() && propia.viajeId().equals(viajeId)
                && propia.asiento() == numero;
            return mia ? EstadoVisible.PROPIO : EstadoVisible.APARTADO;
        }
        return seleccionado != null && seleccionado == numero ? EstadoVisible.SELECCIONADO : EstadoVisible.DISPONIBLE;
    }
}
