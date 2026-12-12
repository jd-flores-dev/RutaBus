package pe.edu.reservas.sockets;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import pe.edu.reservas.dominio.Modelo.CambioAsiento;

/**
 * Arma las lineas JSON que envia el servidor. Una linea = un mensaje, sin saltos de linea internos
 * (Jackson no indenta). Usa el ObjectMapper de Spring: fechas en ISO-8601, igual que la API REST.
 *
 *   {"tipo":"OK","comando":"RETENER","id":"7","datos":{...}}
 *   {"tipo":"ERROR","comando":"RETENER","id":"7","codigo":"CONFLICTO","mensaje":"..."}
 *   {"tipo":"ASIENTO_CAMBIO","viajeId":"LIM-ICA-01","asiento":3,"estado":"RETENIDO","venceEn":"..."}
 *   {"tipo":"RESINCRONIZAR","viajeId":"LIM-ICA-01"}   {"tipo":"PING"}   {"tipo":"ADIOS","motivo":"..."}
 */
public final class MensajesSockets {
    private final ObjectMapper json;

    public MensajesSockets(ObjectMapper json) { this.json = json; }

    public ObjectMapper json() { return json; }

    public String ok(String comando, String id, Object datos) {
        Map<String, Object> m = base("OK");
        m.put("comando", comando);
        if (id != null) m.put("id", id);
        m.put("datos", datos);
        return escribir(m);
    }

    public String error(String comando, String id, String codigo, String mensaje) {
        Map<String, Object> m = base("ERROR");
        if (comando != null) m.put("comando", comando);
        if (id != null) m.put("id", id);
        m.put("codigo", codigo);
        m.put("mensaje", mensaje);
        return escribir(m);
    }

    public String cambio(CambioAsiento cambio) {
        Map<String, Object> m = base("ASIENTO_CAMBIO");
        m.put("viajeId", cambio.viajeId());
        m.put("asiento", cambio.asiento());
        m.put("estado", cambio.estado());
        m.put("venceEn", cambio.venceEn());
        return escribir(m);
    }

    public String resincronizar(String viajeId) {
        Map<String, Object> m = base("RESINCRONIZAR");
        m.put("viajeId", viajeId);
        return escribir(m);
    }

    public String ping() { return escribir(base("PING")); }

    public String adios(String motivo) {
        Map<String, Object> m = base("ADIOS");
        m.put("motivo", motivo);
        return escribir(m);
    }

    private static Map<String, Object> base(String tipo) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tipo", tipo);
        return m;
    }

    private String escribir(Map<String, Object> mensaje) {
        try { return json.writeValueAsString(mensaje); }
        catch (JsonProcessingException e) { throw new IllegalStateException("No se pudo serializar un mensaje", e); }
    }
}
