package pe.edu.reservas.sockets;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * El servidor de sockets dentro de la aplicacion completa, en modo memoria (sin Docker).
 * Cada prueba usa su propio viaje para no depender de las demas.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"reservas.demora-pago-ms=0", "reservas.retencion-segundos=120", "reservas.instancia=sockets-prueba"})
class ServidorSocketsTest {
    @Autowired ServidorSockets servidor;
    @LocalServerPort int puertoWeb;

    ClientePrueba conectar() throws Exception { return new ClientePrueba(servidor.puertoLocal()); }

    /** El viaje n del catalogo (cada prueba usa uno distinto). */
    String viaje(ClientePrueba cliente, int n) throws Exception {
        JsonNode viajes = cliente.pedir("{\"comando\":\"VIAJES\"}").path("datos");
        return viajes.get(n).path("id").asText();
    }

    static String retener(String viajeId, int asiento, String nombre) {
        return "{\"comando\":\"RETENER\",\"viajeId\":\"" + viajeId + "\",\"asiento\":" + asiento
            + ",\"cliente\":\"" + nombre + "\"}";
    }

    @Test void holaDiceLaVersionDelProtocoloYLaInstancia() throws Exception {
        try (ClientePrueba cliente = conectar()) {
            JsonNode hola = cliente.pedir("{\"comando\":\"hola\"}");
            assertEquals("OK", hola.path("tipo").asText());
            assertEquals("HOLA", hola.path("comando").asText());
            assertEquals(1, hola.path("datos").path("protocolo").asInt());
            assertEquals("sockets-prueba", hola.path("datos").path("instancia").asText());
            assertTrue(hola.path("datos").path("hilo").asText().startsWith("socket-lector-"));
        }
    }

    @Test void recorridoCompletoDelProtocoloConAvisosEnVivo() throws Exception {
        try (ClientePrueba cliente = conectar()) {
            String viajeId = viaje(cliente, 3);
            JsonNode ica = cliente.pedir("{\"comando\":\"VIAJES\",\"destino\":\"ica\"}").path("datos");
            assertTrue(ica.size() > 0);
            ica.forEach(v -> assertEquals("Ica", v.path("destino").asText()));
            assertEquals("DISPONIBLE", cliente.pedir("{\"comando\":\"ASIENTOS\",\"viajeId\":\"" + viajeId + "\"}")
                .path("datos").get(0).path("estado").asText());

            JsonNode suscrito = cliente.pedir("{\"comando\":\"SUSCRIBIR\",\"viajeId\":\"" + viajeId + "\"}");
            assertEquals("OK", suscrito.path("tipo").asText());
            assertTrue(suscrito.path("datos").path("asientos").size() >= 40, "la suscripcion trae el estado actual");

            JsonNode retenida = cliente.pedir(retener(viajeId, 1, "Ana"));
            assertEquals("RETENIDA", retenida.path("datos").path("estado").asText());
            String reservaId = retenida.path("datos").path("id").asText();
            JsonNode aviso = cliente.esperarCambio(viajeId, 1, "RETENIDO");
            assertNotNull(aviso, "llega ASIENTO_CAMBIO del asiento apartado");
            assertFalse(aviso.has("cliente"), "el aviso no expone el nombre del pasajero");
            assertTrue(aviso.hasNonNull("venceEn"));

            assertEquals("RETENIDA", cliente.pedir("{\"comando\":\"CONSULTAR\",\"reservaId\":\"" + reservaId + "\"}")
                .path("datos").path("estado").asText());
            assertEquals("CONFIRMADA", cliente.pedir("{\"comando\":\"CONFIRMAR\",\"reservaId\":\"" + reservaId + "\"}")
                .path("datos").path("estado").asText());
            assertNotNull(cliente.esperarCambio(viajeId, 1, "VENDIDO"));

            String otra = cliente.pedir(retener(viajeId, 2, "Luis")).path("datos").path("id").asText();
            assertEquals("CANCELADA", cliente.pedir("{\"comando\":\"CANCELAR\",\"reservaId\":\"" + otra + "\"}")
                .path("datos").path("estado").asText());
            assertNotNull(cliente.esperarCambio(viajeId, 2, "DISPONIBLE"));

            assertEquals("OK", cliente.pedir("{\"comando\":\"DESUSCRIBIR\",\"viajeId\":\"" + viajeId + "\"}").path("tipo").asText());
            cliente.pedir(retener(viajeId, 3, "Eva"));
            assertNull(cliente.esperar(m -> m.path("tipo").asText().equals("ASIENTO_CAMBIO") && m.path("asiento").asInt() == 3,
                Duration.ofMillis(500)), "sin suscripcion ya no llegan avisos");

            assertEquals("PONG", cliente.pedir("{\"comando\":\"PING\"}").path("datos").asText());
            assertEquals("OK", cliente.pedir("{\"comando\":\"SALIR\"}").path("tipo").asText());
            assertNotNull(cliente.esperarTipo("ADIOS"));
            assertTrue(cliente.cerradaPorElServidor(Duration.ofSeconds(5)));
        }
    }

    @Test void jsonMalFormadoOComandoDesconocidoNoCierranLaConexion() throws Exception {
        try (ClientePrueba cliente = conectar()) {
            cliente.enviar("{esto no es json");
            JsonNode roto = cliente.esperarTipo("ERROR");
            assertEquals("FORMATO_INVALIDO", roto.path("codigo").asText());

            cliente.enviar("[1, 2, 3]");
            assertEquals("FORMATO_INVALIDO", cliente.esperarTipo("ERROR").path("codigo").asText());

            JsonNode desconocido = cliente.pedir("{\"comando\":\"VOLAR\"}");
            assertEquals("ERROR", desconocido.path("tipo").asText());
            assertEquals("FORMATO_INVALIDO", desconocido.path("codigo").asText());
            assertEquals("FORMATO_INVALIDO", cliente.pedir("{\"sin\":\"comando\"}").path("codigo").asText());

            assertEquals("OK", cliente.pedir("{\"comando\":\"HOLA\"}").path("tipo").asText(), "la conexion sigue abierta");
        }
    }

    @Test void erroresDeNegocioConLosMismosCodigosQueLaApi() throws Exception {
        try (ClientePrueba cliente = conectar()) {
            String viajeId = viaje(cliente, 4);
            assertEquals("NO_ENCONTRADO", cliente.pedir("{\"comando\":\"ASIENTOS\",\"viajeId\":\"NO-EXISTE\"}").path("codigo").asText());
            assertEquals("NO_ENCONTRADO", cliente.pedir("{\"comando\":\"SUSCRIBIR\",\"viajeId\":\"NO-EXISTE\"}").path("codigo").asText());
            assertEquals("INVALIDO", cliente.pedir(retener(viajeId, 999, "Ana")).path("codigo").asText());
            assertEquals("INVALIDO", cliente.pedir("{\"comando\":\"RETENER\",\"viajeId\":\"" + viajeId + "\",\"asiento\":5}").path("codigo").asText());
            assertEquals("INVALIDO", cliente.pedir("{\"comando\":\"RETENER\",\"viajeId\":\"" + viajeId + "\",\"asiento\":\"cinco\",\"cliente\":\"A\"}").path("codigo").asText());
            assertEquals("INVALIDO", cliente.pedir("{\"comando\":\"CONFIRMAR\",\"reservaId\":\"abc\"}").path("codigo").asText());
            assertEquals("NO_ENCONTRADO", cliente.pedir("{\"comando\":\"CONFIRMAR\",\"reservaId\":\"" + UUID.randomUUID() + "\"}").path("codigo").asText());
            assertEquals("OK", cliente.pedir(retener(viajeId, 5, "Ana")).path("tipo").asText());
            JsonNode conflicto = cliente.pedir(retener(viajeId, 5, "Beto"));
            assertEquals("CONFLICTO", conflicto.path("codigo").asText());
            assertEquals("RETENER", conflicto.path("comando").asText());
        }
    }

    @Test void veinteClientesTcpCompitenPorElMismoAsientoYSoloUnoGana() throws Exception {
        int n = 20;
        List<ClientePrueba> clientes = new ArrayList<>();
        ExecutorService hilos = Executors.newFixedThreadPool(n);
        try {
            for (int i = 0; i < n; i++) clientes.add(conectar());
            String viajeId = viaje(clientes.get(0), 5);
            CountDownLatch salida = new CountDownLatch(1);
            List<Future<JsonNode>> respuestas = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                ClientePrueba cliente = clientes.get(i);
                String nombre = "Comprador" + i;
                respuestas.add(hilos.submit(() -> { salida.await(); return cliente.pedir(retener(viajeId, 7, nombre)); }));
            }
            salida.countDown(); // Todos a la vez.
            Map<String, Integer> resultado = new TreeMap<>();
            for (Future<JsonNode> r : respuestas) {
                JsonNode m = r.get(15, TimeUnit.SECONDS);
                resultado.merge(m.path("tipo").asText().equals("OK") ? "OK" : m.path("codigo").asText(), 1, Integer::sum);
            }
            assertEquals(Map.of("OK", 1, "CONFLICTO", n - 1), resultado);
        } finally {
            hilos.shutdownNow();
            for (ClientePrueba c : clientes) c.close();
        }
    }

    @Test void unSuscriptorSeEnteraDeLoQueSeHacePorLaApiRest() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        try (ClientePrueba cliente = conectar()) {
            String viajeId = viaje(cliente, 6);
            cliente.pedir("{\"comando\":\"SUSCRIBIR\",\"viajeId\":\"" + viajeId + "\"}");
            HttpResponse<String> creada = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puertoWeb + "/api/reservas"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"viajeId\":\"" + viajeId + "\",\"asiento\":9,\"cliente\":\"Web\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(201, creada.statusCode());
            assertNotNull(cliente.esperarCambio(viajeId, 9, "RETENIDO"), "lo apartado por la web llega por el socket");

            String id = creada.body().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
            http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puertoWeb + "/api/reservas/" + id)).DELETE().build(),
                HttpResponse.BodyHandlers.ofString());
            assertNotNull(cliente.esperarCambio(viajeId, 9, "DISPONIBLE"));
        }
    }

    @Test void unaLineaDemasiadoLargaSeRechazaYSeCierra() throws Exception {
        try (ClientePrueba cliente = conectar()) {
            cliente.enviar("{\"comando\":\"HOLA\",\"relleno\":\"" + "x".repeat(10_000) + "\"}");
            assertEquals("FORMATO_INVALIDO", cliente.esperarTipo("ERROR").path("codigo").asText());
            assertTrue(cliente.cerradaPorElServidor(Duration.ofSeconds(5)));
        }
    }
}
