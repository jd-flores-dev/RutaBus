package pe.edu.rutabus.cliente.red;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * UNA conexion TCP con el servidor (puerto 5000): una linea JSON por mensaje, en UTF-8.
 *
 * Hilos:
 * - "lector-socket": lee lineas sin parar. Si la linea trae un "id" que alguien espera, completa
 *   su CompletableFuture; si es un aviso (ASIENTO_CAMBIO, RESINCRONIZAR, ADIOS...), lo entrega al
 *   oyente. Contesta el PING del servidor con PONG. NUNCA espera otra cosa que la red.
 * - Quien pide (nunca el hilo de Swing): escribe la linea y espera SU respuesta con un limite de
 *   tiempo. Las respuestas y los avisos pueden llegar intercalados; el "id" los separa.
 *
 * Si la conexion se corta, todos los pedidos pendientes fallan con SERVIDOR_INALCANZABLE y se
 * avisa una sola vez al oyente (que decide reconectar).
 */
public final class ConexionServidor implements AutoCloseable {
    /** Recibe lo que el servidor envia sin que se lo pidan, y el cierre de la conexion. */
    public interface Oyente {
        void aviso(JsonNode mensaje);
        void cerrada(String motivo);
    }

    static final ObjectMapper JSON = new ObjectMapper();

    private final Socket socket;
    private final Writer salida;
    private final Oyente oyente;
    private final Map<String, CompletableFuture<JsonNode>> pendientes = new ConcurrentHashMap<>();
    private final AtomicLong numerador = new AtomicLong();
    private final AtomicBoolean cerrada = new AtomicBoolean();

    /**
     * @param timeoutLectura sin recibir NADA en este tiempo se da la conexion por muerta (el
     *                       servidor envia PING cada 15 s, asi que 45 s es una red caida).
     */
    public ConexionServidor(String servidor, int puerto, Duration timeoutConexion, Duration timeoutLectura,
                            Oyente oyente) throws IOException {
        this.oyente = oyente;
        socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(servidor, puerto), (int) timeoutConexion.toMillis());
            socket.setSoTimeout((int) timeoutLectura.toMillis());
            socket.setTcpNoDelay(true);
            salida = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            socket.close();
            throw e;
        }
        Thread lector = new Thread(this::leer, "lector-socket");
        lector.setDaemon(true);
        lector.start();
    }

    public static ObjectNode pedido(String comando) {
        return JSON.createObjectNode().put("comando", comando);
    }

    /** Envia el pedido con un id nuevo; el futuro se completa con la respuesta (OK o ERROR). */
    public CompletableFuture<JsonNode> enviar(ObjectNode pedido) {
        String id = "c" + numerador.incrementAndGet();
        CompletableFuture<JsonNode> respuesta = new CompletableFuture<>();
        pendientes.put(id, respuesta);
        try {
            escribir(JSON.writeValueAsString(pedido.deepCopy().put("id", id)));
        } catch (IOException e) {
            pendientes.remove(id);
            respuesta.completeExceptionally(new ErrorServidor(ErrorServidor.INALCANZABLE, "No se pudo enviar el pedido."));
            cerrar("error al escribir: " + e.getMessage());
        }
        return respuesta;
    }

    /** Envia y espera. Devuelve "datos" de la respuesta OK o lanza ErrorServidor. */
    public JsonNode pedir(ObjectNode pedido, Duration espera) throws ErrorServidor {
        CompletableFuture<JsonNode> futuro = enviar(pedido);
        JsonNode respuesta;
        try {
            respuesta = futuro.get(espera.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            futuro.cancel(false);
            throw new ErrorServidor(ErrorServidor.SIN_RESPUESTA, "El servidor no respondió a tiempo.");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ErrorServidor error) throw error;
            throw new ErrorServidor(ErrorServidor.INALCANZABLE, "Se perdió la conexión con el servidor.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ErrorServidor(ErrorServidor.INALCANZABLE, "Operación interrumpida.");
        }
        if ("ERROR".equals(respuesta.path("tipo").asText())) {
            throw new ErrorServidor(respuesta.path("codigo").asText(), respuesta.path("mensaje").asText());
        }
        return respuesta.path("datos");
    }

    /** Varios hilos pueden escribir (pedidos, PONG): una linea completa a la vez. */
    private synchronized void escribir(String linea) throws IOException {
        salida.write(linea);
        salida.write('\n');
        salida.flush();
    }

    private void leer() {
        String motivo = "el servidor cerró la conexión";
        try (BufferedReader entrada = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            String linea;
            while ((linea = entrada.readLine()) != null) {
                JsonNode mensaje;
                try { mensaje = JSON.readTree(linea); }
                catch (IOException e) { continue; } // Una linea ilegible no debe tumbar la conexion.
                String id = mensaje.path("id").asText(null);
                CompletableFuture<JsonNode> esperando = id == null ? null : pendientes.remove(id);
                if (esperando != null) {
                    esperando.complete(mensaje);
                } else if ("PING".equals(mensaje.path("tipo").asText())) {
                    escribir("{\"comando\":\"PONG\"}");
                } else {
                    oyente.aviso(mensaje);
                }
            }
        } catch (SocketTimeoutException e) {
            motivo = "el servidor dejó de responder";
        } catch (IOException e) {
            motivo = cerrada.get() ? "conexión cerrada" : "se perdió la conexión: " + e.getMessage();
        } finally {
            cerrar(motivo);
        }
    }

    /** Cierra una sola vez: falla los pendientes y avisa al oyente. */
    public void cerrar(String motivo) {
        if (!cerrada.compareAndSet(false, true)) return;
        try { socket.close(); } catch (IOException ignorada) { }
        ErrorServidor error = new ErrorServidor(ErrorServidor.INALCANZABLE, "Se perdió la conexión con el servidor.");
        pendientes.values().forEach(f -> f.completeExceptionally(error));
        pendientes.clear();
        oyente.cerrada(motivo);
    }

    public boolean abierta() { return !cerrada.get(); }

    @Override public void close() { cerrar("cerrada por el cliente"); }
}
