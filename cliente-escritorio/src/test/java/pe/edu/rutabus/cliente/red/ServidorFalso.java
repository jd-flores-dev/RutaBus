package pe.edu.rutabus.cliente.red;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.BiFunction;

/**
 * Servidor TCP de prueba que habla el protocolo de RutaBus (una linea JSON por mensaje).
 * Cada prueba decide que contestar con un "guion": pedido -> lineas a enviar (puede devolver
 * avisos antes de la respuesta, o nada para no responder). Guarda todo lo recibido.
 */
final class ServidorFalso implements AutoCloseable {
    static final ObjectMapper JSON = new ObjectMapper();

    private final ServerSocket servidor;
    private final BiFunction<ServidorFalso, JsonNode, List<String>> guion;
    private final List<Conexion> conexiones = new CopyOnWriteArrayList<>();
    final BlockingQueue<JsonNode> recibidos = new LinkedBlockingQueue<>();
    volatile String instancia;

    final class Conexion {
        private final Socket socket;
        private final Writer salida;
        Conexion(Socket socket) throws IOException {
            this.socket = socket;
            salida = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
        }
        synchronized void enviar(String linea) {
            try { salida.write(linea + "\n"); salida.flush(); } catch (IOException ignorada) { }
        }
        void cerrar() { try { socket.close(); } catch (IOException ignorada) { } }
    }

    ServidorFalso(int puerto, String instancia, BiFunction<ServidorFalso, JsonNode, List<String>> guion) throws IOException {
        this.instancia = instancia;
        this.guion = guion;
        servidor = new ServerSocket();
        servidor.setReuseAddress(true);
        servidor.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), puerto));
        Thread aceptador = new Thread(this::aceptar, "falso-aceptador");
        aceptador.setDaemon(true);
        aceptador.start();
    }

    int puerto() { return servidor.getLocalPort(); }

    private void aceptar() {
        while (!servidor.isClosed()) {
            try {
                Conexion c = new Conexion(servidor.accept());
                conexiones.add(c);
                Thread lector = new Thread(() -> leer(c), "falso-lector");
                lector.setDaemon(true);
                lector.start();
            } catch (IOException e) {
                return;
            }
        }
    }

    private void leer(Conexion c) {
        try (BufferedReader entrada = new BufferedReader(new InputStreamReader(c.socket.getInputStream(), StandardCharsets.UTF_8))) {
            String linea;
            while ((linea = entrada.readLine()) != null) {
                JsonNode pedido = JSON.readTree(linea);
                recibidos.add(pedido);
                for (String respuesta : guion.apply(this, pedido)) c.enviar(respuesta);
            }
        } catch (IOException ignorada) {
        } finally {
            conexiones.remove(c);
        }
    }

    /** Envia una linea a todos los clientes conectados (un aviso que nadie pidio). */
    void difundir(String linea) { conexiones.forEach(c -> c.enviar(linea)); }

    int conectados() { return conexiones.size(); }

    /** Espera el siguiente pedido con ese comando (descarta los demas). */
    JsonNode esperarComando(String comando, Duration espera) throws InterruptedException {
        long limite = System.nanoTime() + espera.toNanos();
        while (true) {
            long resta = limite - System.nanoTime();
            JsonNode p = recibidos.poll(Math.max(0, resta), TimeUnit.NANOSECONDS);
            if (p == null) throw new AssertionError("No llego el comando " + comando + " en " + espera);
            if (comando.equals(p.path("comando").asText())) return p;
        }
    }

    @Override public void close() {
        try { servidor.close(); } catch (IOException ignorada) { }
        conexiones.forEach(Conexion::cerrar);
        conexiones.clear();
    }

    // ---- Lineas del protocolo -------------------------------------------------------------------

    static String ok(JsonNode pedido, Object datos) {
        return linea(JSON.createObjectNode().put("tipo", "OK").put("comando", pedido.path("comando").asText())
            .put("id", pedido.path("id").asText()).set("datos", JSON.valueToTree(datos)));
    }

    static String error(JsonNode pedido, String codigo, String mensaje) {
        return linea(JSON.createObjectNode().put("tipo", "ERROR").put("comando", pedido.path("comando").asText())
            .put("id", pedido.path("id").asText()).put("codigo", codigo).put("mensaje", mensaje));
    }

    static String cambio(String viajeId, int asiento, String estado) {
        return linea(JSON.createObjectNode().put("tipo", "ASIENTO_CAMBIO").put("viajeId", viajeId)
            .put("asiento", asiento).put("estado", estado).putNull("venceEn"));
    }

    static String linea(JsonNode nodo) {
        try { return JSON.writeValueAsString(nodo); } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    /** Lista de asientos todos DISPONIBLE, como la envia el servidor. */
    static List<Object> asientosLibres(int capacidad) {
        List<Object> lista = new java.util.ArrayList<>();
        for (int n = 1; n <= capacidad; n++) {
            java.util.Map<String, Object> a = new java.util.LinkedHashMap<>();
            a.put("numero", n);
            a.put("estado", "DISPONIBLE");
            a.put("venceEn", null);
            lista.add(a);
        }
        return lista;
    }
}
