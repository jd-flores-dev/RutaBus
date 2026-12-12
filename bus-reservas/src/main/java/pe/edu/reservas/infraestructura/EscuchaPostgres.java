package pe.edu.reservas.infraestructura;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Properties;
import java.util.function.Consumer;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import pe.edu.reservas.dominio.Modelo.CambioAsiento;
import pe.edu.reservas.dominio.Modelo.EstadoAsiento;

/**
 * Oye los cambios de asiento de TODAS las instancias (perfil postgres).
 *
 * InventarioPostgres hace pg_notify('rutabus_asientos', json) dentro de cada transaccion que
 * cambia un asiento; PostgreSQL entrega el aviso, despues del commit, a cada conexion que hizo
 * LISTEN. Asi un cliente conectado por socket a reservas-1 se entera de un asiento apartado por
 * la web en reservas-2. No depende de RabbitMQ: si RabbitMQ cae, los avisos siguen.
 *
 * - Conexion PROPIA (no del pool Hikari): queda abierta todo el tiempo esperando avisos.
 * - Un hilo dedicado ("escucha-postgres") espera con getNotifications(timeout) y entrega cada
 *   aviso al destino (Suscripciones), que solo encola: este hilo nunca se bloquea por un cliente.
 * - LISTEN/NOTIFY no es durable: si la conexion se corta, los avisos de ese lapso se pierden. Al
 *   reconectar (espera creciente de 1 a 5 s) se pide a los clientes que relean (RESINCRONIZAR).
 */
public final class EscuchaPostgres implements SmartLifecycle {
    private static final Logger LOG = LoggerFactory.getLogger(EscuchaPostgres.class);
    private static final int ESPERA_AVISOS_MS = 1000;

    private final String url;
    private final Properties credenciales = new Properties();
    private final Consumer<CambioAsiento> destino;
    private final Runnable alReconectar;
    private final ObjectMapper json;

    private volatile boolean activo;
    private volatile boolean escuchando;
    private volatile Connection conexion;
    private Thread hilo;

    public EscuchaPostgres(String url, String usuario, String clave, String instancia,
                           Consumer<CambioAsiento> destino, Runnable alReconectar, ObjectMapper json) {
        this.url = url;
        credenciales.setProperty("user", usuario);
        if (clave != null) credenciales.setProperty("password", clave);
        // Visible en pg_stat_activity: se reconoce (y en las pruebas, se corta) esta conexion.
        credenciales.setProperty("ApplicationName", "rutabus-escucha-" + instancia);
        credenciales.setProperty("tcpKeepAlive", "true");
        credenciales.setProperty("connectTimeout", "5");
        this.destino = destino;
        this.alReconectar = alReconectar;
        this.json = json;
    }

    @Override public synchronized void start() {
        if (activo) return;
        activo = true;
        hilo = new Thread(this::escuchar, "escucha-postgres");
        hilo.setDaemon(true);
        hilo.start();
    }

    @Override public void stop() {
        Thread actual;
        synchronized (this) {
            if (!activo) return;
            activo = false;
            actual = hilo;
        }
        cerrar(); // Desbloquea getNotifications.
        try { actual.join(3000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    @Override public boolean isRunning() { return activo; }

    /** true mientras hay una conexion con LISTEN activa (lo usan las pruebas). */
    public boolean escuchando() { return escuchando; }

    private void escuchar() {
        long espera = 1000;
        boolean primeraVez = true;
        while (activo) {
            try {
                conectar();
                LOG.info("Escuchando avisos de asientos en PostgreSQL (canal {})", InventarioPostgres.CANAL_AVISOS);
                if (!primeraVez) alReconectar.run(); // Pudieron perderse avisos mientras no escuchaba.
                primeraVez = false;
                espera = 1000;
                PGConnection pg = conexion.unwrap(PGConnection.class);
                while (activo) {
                    PGNotification[] avisos = pg.getNotifications(ESPERA_AVISOS_MS);
                    if (avisos == null) continue;
                    for (PGNotification aviso : avisos) entregar(aviso.getParameter());
                }
            } catch (SQLException | RuntimeException e) {
                if (!activo) break;
                escuchando = false;
                LOG.warn("Escucha de avisos interrumpida ({}); reintento en {} ms", e.getMessage(), espera);
                cerrar();
                dormir(espera);
                espera = Math.min(espera * 2, 5000);
            }
        }
        escuchando = false;
        cerrar();
    }

    private void conectar() throws SQLException {
        Connection nueva = DriverManager.getConnection(url, credenciales);
        try (Statement sentencia = nueva.createStatement()) {
            sentencia.execute("LISTEN " + InventarioPostgres.CANAL_AVISOS);
        } catch (SQLException e) {
            nueva.close();
            throw e;
        }
        conexion = nueva;
        escuchando = true;
    }

    private void entregar(String carga) {
        try {
            JsonNode n = json.readTree(carga);
            JsonNode vence = n.get("venceEn");
            destino.accept(new CambioAsiento(n.get("viajeId").asText(), n.get("asiento").asInt(),
                EstadoAsiento.valueOf(n.get("estado").asText()),
                vence == null || vence.isNull() ? null : Instant.parse(vence.asText())));
        } catch (Exception e) {
            LOG.warn("Aviso de asiento ignorado ({}): {}", e.toString(), carga);
        }
    }

    private void cerrar() {
        Connection actual = conexion;
        conexion = null;
        if (actual != null) {
            try { actual.close(); } catch (SQLException ignorada) { }
        }
    }

    private void dormir(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); activo = false; }
    }
}
