package pe.edu.reservas.sockets;

import java.io.*;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Un cliente conectado por TCP. Lo atienden DOS hilos, cada uno de su propio pool:
 *
 *   hilo lector  : lee una linea, la pasa al protocolo y espera la siguiente. Puede quedarse
 *                  esperando una confirmacion (semaforo de pagos) sin frenar los avisos.
 *   hilo escritor: CONSUMIDOR de la cola de salida; escribe cada linea en el socket.
 *
 * Productor-consumidor con backpressure: cualquier hilo (el lector, el que difunde un
 * ASIENTO_CAMBIO o el del PING) es PRODUCTOR y deja el mensaje con offer(), que nunca espera.
 * La cola tiene capacidad fija: si se llena, el cliente no esta leyendo (cliente lento o red
 * colgada) y se le desconecta. Asi un cliente lento nunca frena al resto ni agota la memoria.
 */
public final class ConexionCliente {
    private static final Logger LOG = LoggerFactory.getLogger(ConexionCliente.class);
    /** Pildora venenosa: le dice al escritor que termine despues de lo ya encolado. */
    private static final String FIN = new String("FIN");

    /** Una linea que supera el limite: el resto del flujo ya no se puede interpretar. */
    static final class LineaDemasiadoLarga extends IOException {
        LineaDemasiadoLarga(int limite) { super("La linea supera " + limite + " bytes."); }
    }

    private final int numero;
    private final String remoto;
    private final InputStream entrada;
    private final OutputStream salida;
    private final Closeable recurso;
    private final int capacidadCola;
    private final int largoMaximoLinea;
    private final BlockingQueue<String> cola;
    private final Set<String> viajes = ConcurrentHashMap.newKeySet();
    /** false: ya no se aceptan mensajes nuevos (se despidio o se cerro). */
    private final AtomicBoolean abierta = new AtomicBoolean(true);
    /** true: el socket ya se cerro y se avisaron los recursos (una sola vez). */
    private final AtomicBoolean cerrada = new AtomicBoolean();
    private final Consumer<ConexionCliente> alCerrar;
    private volatile String motivoCierre;

    /**
     * @param recurso   el socket: cerrarlo desbloquea al lector y al escritor.
     * @param alCerrar  se ejecuta una sola vez al cerrar (libera el cupo del semaforo y las suscripciones).
     */
    public ConexionCliente(int numero, String remoto, InputStream entrada, OutputStream salida, Closeable recurso,
                           int capacidadCola, int largoMaximoLinea, Consumer<ConexionCliente> alCerrar) {
        this.numero = numero;
        this.remoto = remoto;
        this.entrada = new BufferedInputStream(entrada);
        this.salida = salida;
        this.recurso = recurso;
        this.capacidadCola = capacidadCola;
        this.largoMaximoLinea = largoMaximoLinea;
        // +1: siempre queda lugar para la pildora FIN despues de vaciar la cola.
        this.cola = new ArrayBlockingQueue<>(capacidadCola + 1);
        this.alCerrar = alCerrar;
    }

    public int numero() { return numero; }
    public String remoto() { return remoto; }
    public Set<String> viajes() { return viajes; }
    public boolean abierta() { return abierta.get(); }
    public String motivoCierre() { return motivoCierre; }
    int pendientes() { return cola.size(); }

    /**
     * PRODUCTOR. Encola una linea sin esperar nunca. Devuelve false si la conexion ya no la acepta.
     * Si la cola esta llena, desconecta al cliente: es la regla de backpressure.
     */
    public boolean enviar(String linea) {
        if (!abierta.get()) return false;
        if (cola.size() < capacidadCola && cola.offer(linea)) return true;
        cerrar("cliente lento: su cola de salida llego a " + capacidadCola + " mensajes");
        return false;
    }

    /** Despedida ordenada: el escritor envia lo pendiente, esta ultima linea y cierra. */
    public void despedir(String ultimaLinea, String motivo) {
        if (!abierta.compareAndSet(true, false)) return;
        motivoCierre = motivo;
        if (!cola.offer(ultimaLinea) || !cola.offer(FIN)) {
            cerrarSocket(); // Sin lugar ni para despedirse: cliente lento, se corta.
        }
    }

    /** Cierre inmediato (cliente lento, error de red, apagado). Es idempotente y no se bloquea. */
    public void cerrar(String motivo) {
        if (abierta.compareAndSet(true, false)) motivoCierre = motivo;
        cola.clear();
        cola.offer(FIN); // Despierta al escritor si estaba esperando en take().
        cerrarSocket();
    }

    private void cerrarSocket() {
        if (!cerrada.compareAndSet(false, true)) return;
        try { recurso.close(); } catch (IOException ignorada) { }
        LOG.info("Socket #{} {} cerrado: {}", numero, remoto, motivoCierre);
        alCerrar.accept(this);
    }

    /** CONSUMIDOR. Corre en un hilo del pool de escritores hasta que la conexion se cierra. */
    void escribir() {
        Writer escritor = new BufferedWriter(new OutputStreamWriter(salida, StandardCharsets.UTF_8));
        try {
            while (true) {
                String linea = cola.take(); // Espera sin consumir CPU.
                if (linea == FIN) break;
                escritor.write(linea);
                escritor.write('\n');
                // Agrupa: solo vacia el buffer cuando no queda nada mas por escribir.
                if (cola.isEmpty()) escritor.flush();
            }
            escritor.flush();
            cerrar(motivoCierre == null ? "fin de la conexion" : motivoCierre);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            cerrar("servidor detenido");
        } catch (IOException e) {
            cerrar(motivoCierre == null ? "error al escribir: " + e.getMessage() : motivoCierre);
        }
    }

    /**
     * Corre en un hilo del pool de lectores: lee lineas hasta el fin del flujo, un error o un
     * tiempo sin actividad (setSoTimeout del socket). Cada linea se entrega a {@code atender}.
     */
    void leer(BiConsumer<ConexionCliente, String> atender, Consumer<ConexionCliente> lineaDemasiadoLarga) {
        try {
            String linea;
            while (abierta.get() && (linea = leerLinea()) != null) {
                if (!linea.isBlank()) atender.accept(this, linea);
            }
            if (abierta.get()) cerrar("el cliente cerro la conexion");
        } catch (SocketTimeoutException e) {
            cerrar("sin actividad: no respondio a tiempo (cliente muerto o red caida)");
        } catch (LineaDemasiadoLarga e) {
            lineaDemasiadoLarga.accept(this);
        } catch (IOException e) {
            cerrar(motivoCierre == null ? "error al leer: " + e.getMessage() : motivoCierre);
        }
    }

    /** Lee hasta '\n' en UTF-8, con un limite de bytes. Devuelve null al final del flujo. */
    private String leerLinea() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(128);
        int b;
        while ((b = entrada.read()) != -1) {
            if (b == '\n') return texto(bytes);
            if (bytes.size() >= largoMaximoLinea) throw new LineaDemasiadoLarga(largoMaximoLinea);
            bytes.write(b);
        }
        return bytes.size() == 0 ? null : texto(bytes);
    }

    private static String texto(ByteArrayOutputStream bytes) {
        String linea = bytes.toString(StandardCharsets.UTF_8);
        return linea.endsWith("\r") ? linea.substring(0, linea.length() - 1) : linea;
    }

    @Override public String toString() { return "Socket #" + numero + " " + remoto; }
}
