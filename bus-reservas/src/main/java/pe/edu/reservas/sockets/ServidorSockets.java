package pe.edu.reservas.sockets;

import java.io.IOException;
import java.io.OutputStream;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Servidor TCP del puerto 5000 (v0.5.0). Arranca y se detiene con Spring (SmartLifecycle).
 *
 * CONCURRENCIA
 *
 *   hilo "socket-aceptador" --accept()--> Semaphore cupos (N) --sin cupo--> ERROR SATURADO y cierre
 *                                               | con cupo
 *                                               v
 *        pool fijo de N lectores  : un hilo por cliente; lee pedidos y llama al protocolo
 *        pool fijo de N escritores: un hilo por cliente; vacia su BlockingQueue de salida
 *        hilo "socket-ping"       : cada cierto tiempo encola un PING en cada conexion
 *
 * - Un hilo por conexion DENTRO de un pool de tamano fijo: el codigo de cada cliente es simple
 *   (lectura bloqueante, una linea tras otra) y la cantidad de hilos tiene techo. El semaforo
 *   garantiza que nunca hay mas de N clientes, asi que ninguna tarea queda esperando en el pool.
 * - Semaphore de conexiones: tryAcquire() sin espera. Si no hay cupo se responde y se cierra de
 *   inmediato, en vez de dejar al cliente colgado. El cupo se devuelve al cerrar la conexion.
 * - Productor-consumidor por cliente (ver ConexionCliente): un cliente lento llena SU cola y se le
 *   desconecta; los demas no esperan por el.
 * - Clientes muertos: setSoTimeout en cada socket (sin una linea en ese tiempo, se cierra) y un
 *   PING periodico que el cliente contesta con PONG.
 * - Apagado (docker stop envia SIGTERM): deja de aceptar, despide a cada cliente con ADIOS, espera
 *   un momento a que los escritores terminen y cierra todo. El cliente se reconecta y Nginx lo
 *   lleva a la otra instancia.
 */
public final class ServidorSockets implements SmartLifecycle {
    private static final Logger LOG = LoggerFactory.getLogger(ServidorSockets.class);

    /** Configuracion (reservas.sockets.* en application.properties). */
    public record Opciones(String direccion, int puerto, int maxConexiones, int capacidadCola,
                           Duration intervaloPing, Duration timeoutLectura, int largoMaximoLinea) {
        public Opciones {
            if (maxConexiones < 1 || capacidadCola < 1 || largoMaximoLinea < 64
                    || intervaloPing.isNegative() || intervaloPing.isZero()
                    || timeoutLectura.isNegative() || timeoutLectura.isZero()) {
                throw new IllegalArgumentException("Configuracion de sockets invalida: " + this);
            }
        }
    }

    private final Opciones opciones;
    private final ProtocoloSockets protocolo;
    private final Suscripciones suscripciones;
    private final MensajesSockets mensajes;
    private final Semaphore cupos;
    private final Set<ConexionCliente> conexiones = ConcurrentHashMap.newKeySet();
    private final AtomicInteger numerador = new AtomicInteger();
    private final LongAdder aceptadas = new LongAdder();
    private final LongAdder rechazadas = new LongAdder();
    private final LongAdder desconectadasPorLentitud = new LongAdder();

    private volatile boolean activo;
    private ServerSocket servidor;
    private Thread aceptador;
    private ExecutorService lectores;
    private ExecutorService escritores;
    private ScheduledExecutorService pings;

    public ServidorSockets(Opciones opciones, ProtocoloSockets protocolo, Suscripciones suscripciones,
                           MensajesSockets mensajes) {
        this.opciones = opciones;
        this.protocolo = protocolo;
        this.suscripciones = suscripciones;
        this.mensajes = mensajes;
        this.cupos = new Semaphore(opciones.maxConexiones());
    }

    @Override public synchronized void start() {
        if (activo) return;
        try {
            servidor = new ServerSocket();
            servidor.setReuseAddress(true);
            servidor.bind(new InetSocketAddress(opciones.direccion(), opciones.puerto()), opciones.maxConexiones());
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo abrir el puerto de sockets " + opciones.direccion()
                + ":" + opciones.puerto() + " (esta ocupado?)", e);
        }
        lectores = Executors.newFixedThreadPool(opciones.maxConexiones(), hilos("socket-lector-"));
        escritores = Executors.newFixedThreadPool(opciones.maxConexiones(), hilos("socket-escritor-"));
        pings = Executors.newSingleThreadScheduledExecutor(hilos("socket-ping"));
        long ping = opciones.intervaloPing().toMillis();
        pings.scheduleWithFixedDelay(this::enviarPings, ping, ping, TimeUnit.MILLISECONDS);
        activo = true;
        aceptador = new Thread(this::aceptar, "socket-aceptador");
        aceptador.start();
        LOG.info("Servidor de sockets escuchando en {}:{} (maximo {} conexiones)",
            opciones.direccion(), puertoLocal(), opciones.maxConexiones());
    }

    /** Hilo aceptador: solo acepta y reparte; nunca atiende pedidos. */
    private void aceptar() {
        while (activo) {
            Socket socket;
            try { socket = servidor.accept(); }
            catch (IOException e) {
                if (activo) LOG.warn("Error al aceptar una conexion: {}", e.toString());
                continue;
            }
            if (!cupos.tryAcquire()) { // Sin espera: si no hay cupo, se rechaza ya.
                rechazar(socket);
                continue;
            }
            try { registrar(socket); }
            catch (IOException | RejectedExecutionException e) {
                cupos.release();
                cerrarSilencioso(socket);
            }
        }
    }

    private void registrar(Socket socket) throws IOException {
        socket.setSoTimeout((int) opciones.timeoutLectura().toMillis());
        socket.setTcpNoDelay(true);
        ConexionCliente conexion = new ConexionCliente(numerador.incrementAndGet(),
            socket.getRemoteSocketAddress().toString(), socket.getInputStream(), socket.getOutputStream(), socket,
            opciones.capacidadCola(), opciones.largoMaximoLinea(), this::alCerrar);
        conexiones.add(conexion);
        aceptadas.increment();
        escritores.execute(conexion::escribir);
        lectores.execute(() -> conexion.leer(protocolo::atender, protocolo::lineaDemasiadoLarga));
        LOG.info("Socket #{} conectado desde {} ({} activas)", conexion.numero(), conexion.remoto(), conexiones.size());
        if (!activo) conexion.cerrar("servidor detenido"); // Llego justo durante el apagado.
    }

    /** Se ejecuta una sola vez por conexion, desde el hilo que la cerro. */
    private void alCerrar(ConexionCliente conexion) {
        if (!conexiones.remove(conexion)) return;
        suscripciones.quitar(conexion);
        String motivo = conexion.motivoCierre();
        if (motivo != null && motivo.startsWith("cliente lento")) desconectadasPorLentitud.increment();
        cupos.release();
    }

    private void rechazar(Socket socket) {
        rechazadas.increment();
        try (socket; OutputStream salida = socket.getOutputStream()) {
            // Una linea corta cabe en el buffer del socket: esta escritura no bloquea al aceptador.
            salida.write((mensajes.error(null, null, "SATURADO",
                "El servidor alcanzo su maximo de " + opciones.maxConexiones()
                + " conexiones. Intenta nuevamente en unos segundos.") + "\n").getBytes(StandardCharsets.UTF_8));
            salida.flush();
        } catch (IOException ignorada) { }
        LOG.warn("Conexion rechazada: se alcanzo el maximo de {} conexiones", opciones.maxConexiones());
    }

    private void enviarPings() {
        String ping = mensajes.ping();
        for (ConexionCliente conexion : conexiones) conexion.enviar(ping);
    }

    @Override public void stop() {
        Thread hilo;
        synchronized (this) {
            if (!activo) return;
            activo = false;
            cerrarSilencioso(servidor); // accept() termina con una excepcion.
            hilo = aceptador;
        }
        try { hilo.join(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        pings.shutdownNow();
        String adios = mensajes.adios("el servidor se esta apagando; vuelve a conectarte");
        for (ConexionCliente conexion : conexiones) conexion.despedir(adios, "servidor detenido");
        escritores.shutdown();
        try { escritores.awaitTermination(2, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        for (ConexionCliente conexion : conexiones) conexion.cerrar("servidor detenido");
        escritores.shutdownNow();
        lectores.shutdownNow();
        LOG.info("Servidor de sockets detenido");
    }

    @Override public boolean isRunning() { return activo; }

    /** Puerto real (con reservas.sockets.puerto=0 el sistema elige uno libre: pruebas). */
    public int puertoLocal() {
        ServerSocket actual = servidor;
        return actual == null ? -1 : actual.getLocalPort();
    }

    public Map<String, Object> metricas() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("conexionesActivas", conexiones.size());
        m.put("maxConexiones", opciones.maxConexiones());
        m.put("aceptadas", aceptadas.sum());
        m.put("rechazadasPorLimite", rechazadas.sum());
        m.put("desconectadasPorLentitud", desconectadasPorLentitud.sum());
        return m;
    }

    private static ThreadFactory hilos(String prefijo) {
        AtomicInteger n = new AtomicInteger();
        return tarea -> {
            Thread hilo = new Thread(tarea, prefijo.endsWith("-") ? prefijo + n.incrementAndGet() : prefijo);
            hilo.setDaemon(true);
            return hilo;
        };
    }

    private static void cerrarSilencioso(java.io.Closeable recurso) {
        try { if (recurso != null) recurso.close(); } catch (IOException ignorada) { }
    }
}
