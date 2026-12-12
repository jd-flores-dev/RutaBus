package pe.edu.reservas.sockets;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import pe.edu.reservas.ReservasApplication;
import pe.edu.reservas.aplicacion.ServicioReservas;
import pe.edu.reservas.dominio.ErrorReserva;
import pe.edu.reservas.dominio.Modelo.Viaje;
import static pe.edu.reservas.dominio.ErrorReserva.Tipo.INVALIDO;

/**
 * Protocolo de texto del puerto 5000: una linea JSON por mensaje, en UTF-8.
 *
 *   {"comando":"RETENER","id":"7","viajeId":"LIM-ICA-01","asiento":3,"cliente":"Ana"}
 *
 * "id" es opcional y se devuelve tal cual: el cliente sabe a que pedido corresponde cada
 * respuesta, porque entre respuestas pueden llegar avisos (ASIENTO_CAMBIO).
 *
 * No hay logica de reservas aqui: cada comando llama a ServicioReservas, el mismo que usa la API
 * REST (misma seccion critica, FOR UPDATE, indice unico, semaforo de pagos y outbox). Los codigos
 * de error son los de ApiErrores, mas FORMATO_INVALIDO para un JSON roto o un comando desconocido.
 */
public final class ProtocoloSockets {
    private static final Logger LOG = LoggerFactory.getLogger(ProtocoloSockets.class);
    public static final int VERSION_PROTOCOLO = 1;
    /** Un cliente no necesita mirar mas viajes a la vez; acota la memoria por conexion. */
    static final int MAX_SUSCRIPCIONES = 20;

    /** JSON roto, campo "comando" ausente o comando desconocido. */
    private static final class ErrorFormato extends RuntimeException {
        ErrorFormato(String mensaje) { super(mensaje); }
    }

    private final ServicioReservas servicio;
    private final Suscripciones suscripciones;
    private final MensajesSockets mensajes;
    private final String instancia;

    public ProtocoloSockets(ServicioReservas servicio, Suscripciones suscripciones,
                            MensajesSockets mensajes, String instancia) {
        this.servicio = servicio;
        this.suscripciones = suscripciones;
        this.mensajes = mensajes;
        this.instancia = instancia;
    }

    /** Corre en el hilo lector de la conexion. La respuesta se encola; nunca se escribe aqui. */
    public void atender(ConexionCliente conexion, String linea) {
        String comando = null, id = null;
        try {
            JsonNode pedido;
            try { pedido = mensajes.json().readTree(linea); }
            catch (JsonProcessingException e) { throw new ErrorFormato("El mensaje no es un JSON valido."); }
            if (pedido == null || !pedido.isObject()) throw new ErrorFormato("El mensaje debe ser un objeto JSON.");
            JsonNode campoId = pedido.get("id");
            if (campoId != null && campoId.isValueNode() && !campoId.isNull()) id = campoId.asText();
            if (!pedido.path("comando").isTextual()) throw new ErrorFormato("Falta el campo \"comando\".");
            comando = pedido.get("comando").asText().strip().toUpperCase(Locale.ROOT);
            if (comando.equals("PONG")) return; // Respuesta del cliente a nuestro PING: no se contesta.
            Object datos = ejecutar(comando, pedido, conexion);
            conexion.enviar(mensajes.ok(comando, id, datos));
            if (comando.equals("SALIR")) conexion.despedir(mensajes.adios("hasta luego"), "el cliente pidio SALIR");
        } catch (ErrorFormato e) {
            conexion.enviar(mensajes.error(comando, id, "FORMATO_INVALIDO", e.getMessage()));
        } catch (ErrorReserva e) {
            conexion.enviar(mensajes.error(comando, id, e.tipo().name(), e.getMessage()));
        } catch (DataAccessException | TransactionException e) {
            LOG.warn("Socket #{}: base de datos no disponible: {}", conexion.numero(), e.toString());
            conexion.enviar(mensajes.error(comando, id, "BD_NO_DISPONIBLE",
                "El servicio no puede acceder a sus datos. Intenta nuevamente en unos segundos."));
        } catch (RuntimeException e) {
            LOG.error("Socket #{}: error inesperado en {}", conexion.numero(), comando, e);
            conexion.enviar(mensajes.error(comando, id, "INTERNO", "Error inesperado del servidor."));
        }
    }

    /** Una linea de mas de N bytes: no se puede saber donde empieza la siguiente, se cierra. */
    public void lineaDemasiadoLarga(ConexionCliente conexion) {
        conexion.enviar(mensajes.error(null, null, "FORMATO_INVALIDO", "La linea es demasiado larga."));
        conexion.despedir(mensajes.adios("linea demasiado larga"), "linea demasiado larga");
    }

    private Object ejecutar(String comando, JsonNode p, ConexionCliente conexion) {
        return switch (comando) {
            case "HOLA" -> hola(conexion);
            case "VIAJES" -> viajes(opcional(p, "destino"), opcional(p, "fecha"));
            case "ASIENTOS" -> servicio.asientos(texto(p, "viajeId"));
            case "RETENER" -> servicio.retener(texto(p, "viajeId"), entero(p, "asiento"), texto(p, "cliente"));
            case "CONFIRMAR" -> servicio.confirmar(uuid(p, "reservaId"));
            case "CANCELAR" -> servicio.cancelar(uuid(p, "reservaId"));
            case "CONSULTAR" -> servicio.consultar(uuid(p, "reservaId"));
            case "SUSCRIBIR" -> suscribir(texto(p, "viajeId"), conexion);
            case "DESUSCRIBIR" -> {
                String viajeId = texto(p, "viajeId");
                suscripciones.desuscribir(viajeId, conexion);
                yield Map.of("viajeId", viajeId);
            }
            case "PING" -> "PONG";
            case "SALIR" -> Map.of("mensaje", "Conexion cerrada por el cliente.");
            default -> throw new ErrorFormato("Comando desconocido: " + comando + ".");
        };
    }

    private Map<String, Object> hola(ConexionCliente conexion) {
        Map<String, Object> datos = new LinkedHashMap<>();
        datos.put("protocolo", VERSION_PROTOCOLO);
        datos.put("instancia", instancia);
        datos.put("version", ReservasApplication.VERSION);
        datos.put("conexion", conexion.numero());
        datos.put("hilo", Thread.currentThread().getName());
        return datos;
    }

    private List<Viaje> viajes(String destino, String fecha) {
        return servicio.viajes().stream()
            .filter(v -> destino == null || v.destino().equalsIgnoreCase(destino))
            .filter(v -> fecha == null || v.fecha().toString().equals(fecha))
            .toList();
    }

    /**
     * Primero se suscribe y DESPUES lee el estado: un cambio que ocurra entre ambos llega como
     * aviso, nunca se pierde. Si llega repetido no importa: cada aviso trae el estado completo.
     */
    private Map<String, Object> suscribir(String viajeId, ConexionCliente conexion) {
        if (!conexion.viajes().contains(viajeId) && conexion.viajes().size() >= MAX_SUSCRIPCIONES) {
            throw new ErrorReserva(INVALIDO, "Puedes mirar hasta " + MAX_SUSCRIPCIONES + " viajes a la vez.");
        }
        suscripciones.suscribir(viajeId, conexion);
        try {
            return Map.of("viajeId", viajeId, "asientos", servicio.asientos(viajeId));
        } catch (RuntimeException e) {
            suscripciones.desuscribir(viajeId, conexion); // Viaje inexistente o base caida.
            throw e;
        }
    }

    private static String opcional(JsonNode p, String campo) {
        JsonNode valor = p.get(campo);
        return valor == null || valor.isNull() || valor.asText().isBlank() ? null : valor.asText().strip();
    }

    private static String texto(JsonNode p, String campo) {
        JsonNode valor = p.get(campo);
        if (valor == null || !valor.isTextual() || valor.asText().isBlank()) {
            throw new ErrorReserva(INVALIDO, "Falta el campo \"" + campo + "\" (texto).");
        }
        return valor.asText();
    }

    private static int entero(JsonNode p, String campo) {
        JsonNode valor = p.get(campo);
        if (valor == null || !valor.canConvertToInt() || !valor.isIntegralNumber()) {
            throw new ErrorReserva(INVALIDO, "Falta el campo \"" + campo + "\" (numero entero).");
        }
        return valor.asInt();
    }

    private static UUID uuid(JsonNode p, String campo) {
        try { return UUID.fromString(texto(p, campo)); }
        catch (IllegalArgumentException e) {
            throw new ErrorReserva(INVALIDO, "El campo \"" + campo + "\" no es un identificador valido.");
        }
    }
}
