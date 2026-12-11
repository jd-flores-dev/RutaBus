package pe.edu.reservas.infraestructura;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import pe.edu.reservas.ReservasApplication;
import pe.edu.reservas.sockets.ClientePrueba;
import pe.edu.reservas.sockets.ServidorSockets;

/**
 * LA PRUEBA DISTRIBUIDA: dos aplicaciones completas (como reservas-1 y reservas-2), cada una con
 * su servidor de sockets, su pool de conexiones y su escucha LISTEN, sobre la misma PostgreSQL.
 * Un cliente conectado por socket a la instancia A se entera de lo que pasa en la instancia B,
 * aunque sea por la API REST. Ninguna memoria de Java se comparte entre A y B.
 */
class SocketsDosInstanciasIT {
    static ConfigurableApplicationContext a, b;
    static HikariDataSource control;
    static JdbcTemplate jdbc;
    static List<String> viajes;
    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    final ObjectMapper json = new ObjectMapper();

    @BeforeAll static void dosInstancias() throws Exception {
        PostgresDePrueba.reiniciarEsquema();
        a = instancia("reservas-A");
        b = instancia("reservas-B");
        control = PostgresDePrueba.nuevoPool(2);
        jdbc = new JdbcTemplate(control);
        viajes = jdbc.queryForList("SELECT id FROM viaje ORDER BY id", String.class);
        for (ConfigurableApplicationContext app : List.of(a, b)) {
            EscuchaPostgres escucha = app.getBean(EscuchaPostgres.class);
            esperarHasta(escucha::escuchando);
        }
    }

    /** Argumentos de linea de comandos: tienen prioridad sobre application.properties. */
    static ConfigurableApplicationContext instancia(String nombre) {
        return new SpringApplicationBuilder(ReservasApplication.class).profiles("postgres").run(
            "--server.port=0", "--reservas.sockets.puerto=0", "--reservas.instancia=" + nombre,
            "--spring.datasource.url=" + PostgresDePrueba.url(),
            "--spring.datasource.username=" + PostgresDePrueba.usuario(),
            "--spring.datasource.password=" + PostgresDePrueba.clave(),
            "--reservas.demora-pago-ms=0", "--reservas.retencion-segundos=120", "--spring.main.banner-mode=off");
    }

    @AfterAll static void apagar() {
        if (b != null) b.close();
        if (a != null) a.close();
        if (control != null) control.close();
    }

    static int puertoWeb(ConfigurableApplicationContext app) {
        return Integer.parseInt(app.getEnvironment().getProperty("local.server.port"));
    }

    static ClientePrueba socket(ConfigurableApplicationContext app) throws Exception {
        return new ClientePrueba(app.getBean(ServidorSockets.class).puertoLocal());
    }

    JsonNode rest(ConfigurableApplicationContext app, String metodo, String ruta, String cuerpo) throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puertoWeb(app) + ruta))
            .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
            .method(metodo, cuerpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(cuerpo))
            .build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(r.statusCode() < 300, metodo + " " + ruta + " -> " + r.statusCode() + " " + r.body());
        return json.readTree(r.body());
    }

    static String reserva(String viajeId, int asiento, String cliente) {
        return "{\"viajeId\":\"" + viajeId + "\",\"asiento\":" + asiento + ",\"cliente\":\"" + cliente + "\"}";
    }

    static String suscribir(String viajeId) { return "{\"comando\":\"SUSCRIBIR\",\"viajeId\":\"" + viajeId + "\"}"; }

    @Test void loQueSeHacePorRestEnBLlegaAlClienteSuscritoEnA() throws Exception {
        String viajeId = viajes.get(10);
        try (ClientePrueba enA = socket(a); ClientePrueba enB = socket(b)) {
            assertEquals("reservas-A", enA.pedir("{\"comando\":\"HOLA\"}").path("datos").path("instancia").asText());
            assertEquals("OK", enA.pedir(suscribir(viajeId)).path("tipo").asText());

            String id = rest(b, "POST", "/api/reservas", reserva(viajeId, 3, "Web en B")).path("id").asText();
            assertNotNull(enA.esperarCambio(viajeId, 3, "RETENIDO"), "A se entera de lo apartado en B");
            rest(b, "POST", "/api/reservas/" + id + "/confirmacion", null);
            assertNotNull(enA.esperarCambio(viajeId, 3, "VENDIDO"), "A se entera de la venta en B");

            String otra = rest(b, "POST", "/api/reservas", reserva(viajeId, 4, "Web en B")).path("id").asText();
            assertNotNull(enA.esperarCambio(viajeId, 4, "RETENIDO"));
            rest(b, "DELETE", "/api/reservas/" + otra, null);
            assertNotNull(enA.esperarCambio(viajeId, 4, "DISPONIBLE"), "A se entera de la cancelacion en B");

            // Tambien por socket: un cliente de B aparta y el de A lo ve.
            assertEquals("OK", enB.pedir("{\"comando\":\"RETENER\",\"viajeId\":\"" + viajeId
                + "\",\"asiento\":5,\"cliente\":\"Socket en B\"}").path("tipo").asText());
            assertNotNull(enA.esperarCambio(viajeId, 5, "RETENIDO"));
        }
    }

    @Test void unVencimientoMarcadoPorCualquierInstanciaSeAvisa() throws Exception {
        String viajeId = viajes.get(11);
        try (ClientePrueba enA = socket(a)) {
            enA.pedir(suscribir(viajeId));
            String id = rest(b, "POST", "/api/reservas", reserva(viajeId, 6, "Vence")).path("id").asText();
            assertNotNull(enA.esperarCambio(viajeId, 6, "RETENIDO"));
            // Se adelanta el vencimiento; los expiradores de A y B (cada 1 s) lo marcan y lo avisan.
            jdbc.update("""
                UPDATE reserva SET creada_en = clock_timestamp() - interval '3 seconds',
                                   vence_en = clock_timestamp() - interval '1 second'
                WHERE id = ?::uuid""", id); // creada_en < vence_en: lo exige la tabla.
            assertNotNull(enA.esperarCambio(viajeId, 6, "DISPONIBLE"));
            assertEquals("EXPIRADA", jdbc.queryForObject("SELECT estado FROM reserva WHERE id = ?::uuid", String.class, id));
        }
    }

    @Test void dosClientesEnInstanciasDistintasCompitenYSoloUnoGanaYSeAvisaUnaVez() throws Exception {
        String viajeId = viajes.get(12);
        ExecutorService hilos = Executors.newFixedThreadPool(2);
        try (ClientePrueba observador = socket(a); ClientePrueba enA = socket(a); ClientePrueba enB = socket(b)) {
            observador.pedir(suscribir(viajeId));
            CountDownLatch salida = new CountDownLatch(1);
            String pedido = "{\"comando\":\"RETENER\",\"viajeId\":\"" + viajeId + "\",\"asiento\":8,\"cliente\":\"%s\"}";
            Future<JsonNode> deA = hilos.submit(() -> { salida.await(); return enA.pedir(pedido.formatted("Desde A")); });
            Future<JsonNode> deB = hilos.submit(() -> { salida.await(); return enB.pedir(pedido.formatted("Desde B")); });
            salida.countDown();
            List<String> resultados = new ArrayList<>(List.of(resultado(deA.get(20, TimeUnit.SECONDS)),
                resultado(deB.get(20, TimeUnit.SECONDS))));
            Collections.sort(resultados);
            assertEquals(List.of("CONFLICTO", "OK"), resultados);

            assertNotNull(observador.esperarCambio(viajeId, 8, "RETENIDO"));
            Thread.sleep(1000); // Un rechazo no debe avisar nada: solo hubo un cambio real.
            assertEquals(0, observador.recibidos(m -> m.path("tipo").asText().equals("ASIENTO_CAMBIO")
                && m.path("asiento").asInt() == 8).size(), "el perdedor no genera un segundo aviso");
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM reserva WHERE viaje_id = ? AND asiento = 8",
                Integer.class, viajeId));
        } finally {
            hilos.shutdownNow();
        }
    }

    static String resultado(JsonNode respuesta) {
        return respuesta.path("tipo").asText().equals("OK") ? "OK" : respuesta.path("codigo").asText();
    }

    @Test void siSeCortaLaEscuchaSeReconectaYPideResincronizar() throws Exception {
        String viajeId = viajes.get(13);
        try (ClientePrueba enA = socket(a)) {
            enA.pedir(suscribir(viajeId));
            Integer cortadas = jdbc.queryForObject("""
                SELECT count(pg_terminate_backend(pid)) FROM pg_stat_activity
                WHERE application_name = 'rutabus-escucha-reservas-A'""", Integer.class);
            assertEquals(1, cortadas, "se corto la conexion LISTEN de A");
            JsonNode resincronizar = enA.esperarTipo("RESINCRONIZAR", Duration.ofSeconds(15));
            assertNotNull(resincronizar, "al reconectar, A pide a sus clientes que relean");
            assertEquals(viajeId, resincronizar.path("viajeId").asText());

            rest(b, "POST", "/api/reservas", reserva(viajeId, 9, "Despues del corte"));
            assertNotNull(enA.esperarCambio(viajeId, 9, "RETENIDO"), "los avisos siguen llegando");
        }
    }

    static void esperarHasta(java.util.function.BooleanSupplier condicion) throws InterruptedException {
        long fin = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (!condicion.getAsBoolean()) {
            if (System.nanoTime() > fin) fail("La condicion no se cumplio a tiempo");
            Thread.sleep(50);
        }
    }
}
