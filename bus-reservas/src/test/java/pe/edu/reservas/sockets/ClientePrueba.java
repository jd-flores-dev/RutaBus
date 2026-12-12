package pe.edu.reservas.sockets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Cliente TCP minimo para las pruebas: un hilo lee lineas y las deja en una cola; la prueba
 * espera el mensaje que le interesa (por id, por tipo) y guarda los demas para despues, porque
 * los avisos (ASIENTO_CAMBIO, PING) pueden llegar intercalados con las respuestas.
 */
public final class ClientePrueba implements AutoCloseable {
    public static final Duration ESPERA = Duration.ofSeconds(10);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNode CERRADA = JSON.createObjectNode().put("tipo", "__CERRADA__");

    private final Socket socket;
    private final Writer salida;
    private final LinkedBlockingQueue<JsonNode> llegados = new LinkedBlockingQueue<>();
    private final List<JsonNode> guardados = new ArrayList<>();
    private int siguienteId;
    private volatile boolean cerrada;
    private final boolean respondePings;

    public ClientePrueba(int puerto) throws IOException { this(puerto, true); }

    /** @param respondePings false: un cliente "mudo" que nunca contesta el PING del servidor. */
    public ClientePrueba(int puerto, boolean respondePings) throws IOException {
        this.respondePings = respondePings;
        socket = new Socket();
        socket.connect(new InetSocketAddress("127.0.0.1", puerto), 3000);
        salida = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
        Thread lector = new Thread(this::leer, "cliente-prueba-" + puerto);
        lector.setDaemon(true);
        lector.start();
    }

    private void leer() {
        try (BufferedReader entrada = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            String linea;
            while ((linea = entrada.readLine()) != null) {
                JsonNode mensaje = JSON.readTree(linea);
                if (respondePings && mensaje.path("tipo").asText().equals("PING")) enviar("{\"comando\":\"PONG\"}");
                llegados.add(mensaje);
            }
        } catch (IOException ignorada) {
        } finally {
            llegados.add(CERRADA);
        }
    }

    /** Envia una linea tal cual (puede ser un JSON roto a proposito). */
    public synchronized void enviar(String linea) throws IOException {
        salida.write(linea);
        salida.write('\n');
        salida.flush();
    }

    /** Envia el pedido con un "id" nuevo y espera la respuesta (OK o ERROR) con ese id. */
    public JsonNode pedir(String pedidoJson) throws Exception {
        ObjectNode pedido = (ObjectNode) JSON.readTree(pedidoJson);
        String id = "p" + (++siguienteId);
        pedido.put("id", id);
        enviar(JSON.writeValueAsString(pedido));
        return esperar(m -> id.equals(m.path("id").asText(null)), ESPERA);
    }

    public JsonNode esperarTipo(String tipo) throws InterruptedException { return esperarTipo(tipo, ESPERA); }

    public JsonNode esperarTipo(String tipo, Duration espera) throws InterruptedException {
        return esperar(m -> tipo.equals(m.path("tipo").asText()), espera);
    }

    /** ASIENTO_CAMBIO de un asiento con un estado dado. */
    public JsonNode esperarCambio(String viajeId, int asiento, String estado) throws InterruptedException {
        return esperar(m -> m.path("tipo").asText().equals("ASIENTO_CAMBIO") && m.path("viajeId").asText().equals(viajeId)
            && m.path("asiento").asInt() == asiento && m.path("estado").asText().equals(estado), ESPERA);
    }

    /** El primer mensaje que cumple la condicion, o null si no llega a tiempo. */
    public JsonNode esperar(Predicate<JsonNode> condicion, Duration espera) throws InterruptedException {
        for (Iterator<JsonNode> it = guardados.iterator(); it.hasNext(); ) {
            JsonNode m = it.next();
            if (condicion.test(m)) { it.remove(); return m; }
        }
        long limite = System.nanoTime() + espera.toNanos();
        while (true) {
            long resta = limite - System.nanoTime();
            if (resta <= 0) return null;
            JsonNode m = llegados.poll(resta, TimeUnit.NANOSECONDS);
            if (m == null) return null;
            if (m == CERRADA) { cerrada = true; llegados.add(CERRADA); return null; }
            if (condicion.test(m)) return m;
            guardados.add(m);
        }
    }

    /** true si el servidor cerro la conexion dentro del plazo. */
    public boolean cerradaPorElServidor(Duration espera) throws InterruptedException {
        if (cerrada) return true;
        esperar(m -> false, espera);
        return cerrada;
    }

    /** Todos los mensajes guardados o ya llegados que cumplen la condicion (sin esperar). */
    public List<JsonNode> recibidos(Predicate<JsonNode> condicion) {
        List<JsonNode> todos = new ArrayList<>(guardados);
        llegados.forEach(m -> { if (m != CERRADA) todos.add(m); });
        return todos.stream().filter(condicion).toList();
    }

    @Override public void close() throws IOException { socket.close(); }
}
