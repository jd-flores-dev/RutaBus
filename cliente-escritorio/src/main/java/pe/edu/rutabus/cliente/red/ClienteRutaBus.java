package pe.edu.rutabus.cliente.red;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import pe.edu.rutabus.cliente.modelo.MapaAsientos;
import pe.edu.rutabus.cliente.modelo.Reserva;
import pe.edu.rutabus.cliente.modelo.Viaje;

/**
 * El servidor visto desde el cliente: operaciones de reserva, avisos en vivo y RECONEXION.
 *
 * - Las operaciones (viajes, retener, confirmar...) BLOQUEAN hasta la respuesta: la interfaz las
 *   llama desde un hilo propio, nunca desde el hilo de Swing.
 * - Un hilo "reconexion" (ScheduledExecutorService) abre la conexion y, si se cae, reintenta cada
 *   1, 2, 4 y luego 5 segundos. Al volver se presenta (HOLA), se vuelve a suscribir al viaje que
 *   se estaba mirando (la respuesta trae el mapa al dia) y consulta la reserva propia. Asi nada
 *   de lo que paso mientras estaba desconectado queda sin ver.
 * - El hilo lector del socket nunca se bloquea: lo que requiere pedir algo al servidor (por ejemplo,
 *   tras RESINCRONIZAR) se hace en el hilo "reconexion".
 *
 * Fotos del mapa sin perder avisos: el servidor suscribe ANTES de leer los asientos, asi que un
 * aviso puede llegar antes que la respuesta y referirse a un cambio que la foto no vio. Mientras
 * se espera una foto, los avisos de ese viaje se guardan en una "captura"; al llegar la foto se le
 * aplican encima. Entregar los avisos y entregar la foto se hace bajo el mismo lock, de modo que
 * todo aviso queda incluido en la foto o se entrega despues de ella: nunca se pierde.
 *
 * Los metodos del Oyente se llaman desde estos hilos y deben volver enseguida: la interfaz solo
 * los pasa a Swing con SwingUtilities.invokeLater.
 */
public final class ClienteRutaBus implements ConexionServidor.Oyente {
    public enum Estado { CONECTANDO, CONECTADO, RECONECTANDO, CERRADO }

    public interface Oyente {
        /** detalle: instancia que atiende (CONECTADO) o motivo (RECONECTANDO). */
        void estado(Estado estado, String detalle);
        void cambioAsiento(String viajeId, int asiento, String estado, Instant venceEn);
        /** Foto completa del viaje mirado: al mirarlo, al reconectar o tras RESINCRONIZAR. */
        void mapaCompleto(MapaAsientos mapa);
        /** Estado al dia de la reserva propia, tras reconectar. */
        void reservaActualizada(Reserva reserva);
        /** Un mensaje para el usuario que no responde a ningun pedido (por ejemplo, servidor saturado). */
        void aviso(String codigo, String mensaje);
    }

    /** Tiempos; las pruebas usan valores cortos. */
    public record Opciones(Duration timeoutConexion, Duration timeoutLectura, Duration esperaRespuesta,
                           Duration primerReintento, Duration maximoReintento) {
        public static Opciones normales() {
            return new Opciones(Duration.ofSeconds(4), Duration.ofSeconds(45), Duration.ofSeconds(15),
                Duration.ofSeconds(1), Duration.ofSeconds(5));
        }
    }

    private record Cambio(String viajeId, int asiento, String estado, Instant venceEn) {}
    private record Captura(String viajeId, List<Cambio> cambios) {}

    private final String servidor;
    private final int puerto;
    private final Opciones opciones;
    private final Oyente oyente;
    private final ScheduledExecutorService reconexion;
    private final List<Captura> capturas = new ArrayList<>(); // Protegida por si misma.

    private volatile ConexionServidor conexion;
    private volatile String instancia;
    private volatile String viajeMirado;
    private volatile UUID reservaPropia;
    private volatile boolean cerrado;
    private long esperaActualMs; // Solo la usa el hilo "reconexion".

    public ClienteRutaBus(String servidor, int puerto, Opciones opciones, Oyente oyente) {
        this.servidor = servidor;
        this.puerto = puerto;
        this.opciones = opciones;
        this.oyente = oyente;
        this.esperaActualMs = opciones.primerReintento().toMillis();
        reconexion = Executors.newSingleThreadScheduledExecutor(tarea -> {
            Thread hilo = new Thread(tarea, "reconexion");
            hilo.setDaemon(true);
            return hilo;
        });
    }

    public void iniciar() {
        oyente.estado(Estado.CONECTANDO, servidor + ":" + puerto);
        reconexion.execute(this::conectar);
    }

    public void cerrar() {
        cerrado = true;
        ConexionServidor actual = conexion;
        if (actual != null) {
            try { actual.enviar(ConexionServidor.pedido("SALIR")); } catch (RuntimeException ignorada) { }
            actual.close();
        }
        reconexion.shutdownNow();
        oyente.estado(Estado.CERRADO, "");
    }

    public String servidor() { return servidor + ":" + puerto; }
    public String instancia() { return instancia; }
    public boolean conectado() { ConexionServidor c = conexion; return c != null && c.abierta(); }

    /** Corre en el hilo "reconexion". */
    private void conectar() {
        if (cerrado) return;
        ConexionServidor nueva;
        try {
            nueva = new ConexionServidor(servidor, puerto, opciones.timeoutConexion(), opciones.timeoutLectura(), this);
        } catch (IOException e) {
            programarReintento(describir(e));
            return;
        }
        try {
            JsonNode hola = nueva.pedir(ConexionServidor.pedido("HOLA"), opciones.esperaRespuesta());
            conexion = nueva;
            instancia = hola.path("instancia").asText("?");
            // Volver a lo que se estaba mirando: la foto trae los cambios ocurridos mientras no hubo conexion.
            String viaje = viajeMirado;
            if (viaje != null) {
                try {
                    foto(nueva, "SUSCRIBIR", viaje);
                } catch (ErrorServidor e) {
                    if (!olvidable(e)) throw e;
                    viajeMirado = null; // El viaje ya no existe (base renovada): no es motivo para reconectar.
                }
            }
            UUID propia = reservaPropia;
            if (propia != null) {
                try {
                    oyente.reservaActualizada(Reserva.desde(nueva.pedir(
                        ConexionServidor.pedido("CONSULTAR").put("reservaId", propia.toString()), opciones.esperaRespuesta())));
                } catch (ErrorServidor e) {
                    if (!olvidable(e)) throw e;
                    reservaPropia = null;
                    oyente.aviso(e.codigo(), "Tu reserva anterior ya no existe en este servidor.");
                }
            }
            esperaActualMs = opciones.primerReintento().toMillis();
            oyente.estado(Estado.CONECTADO, instancia);
        } catch (ErrorServidor e) {
            nueva.cerrar("fallo al presentarse: " + e.getMessage()); // cerrada() programa el reintento.
        }
    }

    private void programarReintento(String motivo) {
        if (cerrado) return;
        long espera = esperaActualMs;
        esperaActualMs = Math.min(esperaActualMs * 2, opciones.maximoReintento().toMillis());
        oyente.estado(Estado.RECONECTANDO, motivo + " · reintento en " + Math.max(1, Math.round(espera / 1000.0)) + " s");
        try { reconexion.schedule(this::conectar, espera, TimeUnit.MILLISECONDS); }
        catch (RuntimeException ignorada) { } // Se estaba cerrando.
    }

    /** Pide los asientos (SUSCRIBIR o ASIENTOS) sin perder los avisos que llegan mientras tanto. */
    private void foto(ConexionServidor con, String comando, String viajeId) throws ErrorServidor {
        Captura captura = new Captura(viajeId, new ArrayList<>());
        synchronized (capturas) { capturas.add(captura); }
        try {
            JsonNode datos = con.pedir(ConexionServidor.pedido(comando).put("viajeId", viajeId), opciones.esperaRespuesta());
            JsonNode asientos = "SUSCRIBIR".equals(comando) ? datos.path("asientos") : datos;
            synchronized (capturas) {
                capturas.remove(captura);
                MapaAsientos mapa = MapaAsientos.desde(viajeId, asientos);
                for (Cambio c : captura.cambios()) mapa.aplicar(c.viajeId(), c.asiento(), c.estado(), c.venceEn());
                oyente.mapaCompleto(mapa); // El mapa pasa a Swing con invokeLater: a partir de ahi solo lo toca Swing.
            }
        } finally {
            synchronized (capturas) { capturas.remove(captura); }
        }
    }

    // ---- Avisos del socket (hilo "lector-socket": no se bloquea aqui) -----------------------

    @Override public void aviso(JsonNode m) {
        switch (m.path("tipo").asText()) {
            case "ASIENTO_CAMBIO" -> {
                String vence = m.path("venceEn").asText(null);
                Cambio c = new Cambio(m.path("viajeId").asText(), m.path("asiento").asInt(), m.path("estado").asText(),
                    vence == null || vence.equals("null") ? null : Instant.parse(vence));
                synchronized (capturas) {
                    for (Captura captura : capturas) if (captura.viajeId().equals(c.viajeId())) captura.cambios().add(c);
                    oyente.cambioAsiento(c.viajeId(), c.asiento(), c.estado(), c.venceEn());
                }
            }
            case "RESINCRONIZAR" -> {
                String viaje = m.path("viajeId").asText();
                reconexion.execute(() -> releer(viaje));
            }
            case "ERROR" -> oyente.aviso(m.path("codigo").asText(), m.path("mensaje").asText());
            default -> { } // ADIOS u otros: el cierre llega enseguida por cerrada().
        }
    }

    @Override public void cerrada(String motivo) {
        conexion = null;
        if (cerrado) return;
        try { reconexion.execute(() -> programarReintento(motivo)); }
        catch (RuntimeException ignorada) { } // Se estaba cerrando.
    }

    private void releer(String viaje) {
        ConexionServidor actual = conexion;
        if (!viaje.equals(viajeMirado) || actual == null) return;
        try { foto(actual, "ASIENTOS", viaje); }
        catch (ErrorServidor ignorada) { } // Si fallo, la reconexion volvera a traer el mapa.
    }

    // ---- Operaciones (bloqueantes; llamar fuera del hilo de Swing) ----------------------------

    private ConexionServidor actual() throws ErrorServidor {
        ConexionServidor actual = conexion;
        if (actual == null || !actual.abierta()) {
            throw new ErrorServidor(ErrorServidor.INALCANZABLE, "Sin conexión con el servidor.");
        }
        return actual;
    }

    private JsonNode pedir(ObjectNode pedido) throws ErrorServidor {
        return actual().pedir(pedido, opciones.esperaRespuesta());
    }

    public List<Viaje> viajes() throws ErrorServidor {
        List<Viaje> viajes = new ArrayList<>();
        for (JsonNode v : pedir(ConexionServidor.pedido("VIAJES"))) viajes.add(Viaje.desde(v));
        return viajes;
    }

    /**
     * Deja de mirar el viaje anterior y se suscribe a este. La foto de sus asientos llega por
     * Oyente.mapaCompleto, y desde ahi los avisos lo mantienen al dia.
     */
    public void mirar(String viajeId) throws ErrorServidor {
        String anterior = viajeMirado;
        viajeMirado = viajeId;
        ConexionServidor con = actual();
        if (anterior != null && !anterior.equals(viajeId)) {
            try { con.pedir(ConexionServidor.pedido("DESUSCRIBIR").put("viajeId", anterior), opciones.esperaRespuesta()); }
            catch (ErrorServidor ignorada) { }
        }
        foto(con, "SUSCRIBIR", viajeId);
    }

    public Reserva retener(String viajeId, int asiento, String cliente) throws ErrorServidor {
        Reserva r = Reserva.desde(pedir(ConexionServidor.pedido("RETENER").put("viajeId", viajeId)
            .put("asiento", asiento).put("cliente", cliente)));
        reservaPropia = r.id();
        return r;
    }

    public Reserva confirmar(UUID id) throws ErrorServidor {
        return Reserva.desde(pedir(ConexionServidor.pedido("CONFIRMAR").put("reservaId", id.toString())));
    }

    public Reserva cancelar(UUID id) throws ErrorServidor {
        return Reserva.desde(pedir(ConexionServidor.pedido("CANCELAR").put("reservaId", id.toString())));
    }

    public Reserva consultar(UUID id) throws ErrorServidor {
        return Reserva.desde(pedir(ConexionServidor.pedido("CONSULTAR").put("reservaId", id.toString())));
    }

    /** La reserva a recuperar al (re)conectar; null: ninguna. */
    public void recordarReserva(UUID id) { reservaPropia = id; }

    /** Errores que se resuelven olvidando el dato, no reconectando. */
    private static boolean olvidable(ErrorServidor e) {
        return e.codigo().equals("NO_ENCONTRADO") || e.codigo().equals("INVALIDO");
    }

    static String describir(IOException e) {
        if (e instanceof UnknownHostException) return "no se encontró el servidor: revisa el nombre o la IP";
        if (e instanceof ConnectException) return "conexión rechazada";
        if (e instanceof SocketTimeoutException) return "el servidor no contesta";
        return "sin conexión (" + e.getMessage() + ")";
    }
}
