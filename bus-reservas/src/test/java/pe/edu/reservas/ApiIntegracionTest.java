package pe.edu.reservas;

import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import static org.junit.jupiter.api.Assertions.*;

/** Pruebas HTTP reales contra un servidor en un puerto libre. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"reservas.demora-pago-ms=0", "reservas.retencion-segundos=120"})
class ApiIntegracionTest {
    @LocalServerPort int puerto;
    @Autowired ObjectMapper json;
    final HttpClient cliente = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    HttpResponse<String> enviar(String metodo, String ruta, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + ruta))
            .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
            .method(metodo, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .build();
        return cliente.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test void laWebYLaConectividadSeSirvenDesdeLaMismaAplicacion() throws Exception {
        var inicio = enviar("GET", "/", null);
        assertEquals(200, inicio.statusCode());
        assertTrue(inicio.body().contains("RutaBus"));
        var hola = enviar("GET", "/hola", null);
        assertEquals(200, hola.statusCode());
        assertTrue(json.readTree(hola.body()).has("hilo"));
    }

    @Test void laDescripcionOpenApiYSwaggerUiEstanDisponibles() throws Exception {
        var documento = enviar("GET", "/v3/api-docs", null);
        assertEquals(200, documento.statusCode());
        JsonNode api = json.readTree(documento.body());
        assertEquals("RutaBus · API REST de reservas", api.at("/info/title").asText());
        assertEquals(ReservasApplication.VERSION, api.at("/info/version").asText());
        assertTrue(api.at("/paths").has("/api/reservas"));
        assertTrue(api.at("/paths").has("/api/viajes/{viajeId}/asientos"));
        assertTrue(api.at("/paths/~1api~1reservas/post/responses").has("409"), "documenta el conflicto");
        var interfaz = enviar("GET", "/swagger-ui/index.html", null);
        assertEquals(200, interfaz.statusCode());
        assertTrue(interfaz.body().contains("Swagger UI"));
    }

    @Test void cienSolicitudesHttpSoloCreanUnaReserva() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch inicio = new CountDownLatch(1);
        try {
            List<Future<Integer>> resultados = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                final int n = i;
                resultados.add(pool.submit(() -> {
                    if (!inicio.await(5, TimeUnit.SECONDS)) throw new AssertionError("Inicio agotado");
                    return enviar("POST", "/api/reservas", "{\"viajeId\":\"LIM-ICA-01\",\"asiento\":20,\"cliente\":\"Cliente " + n + "\"}").statusCode();
                }));
            }
            inicio.countDown();
            int creadas = 0, conflictos = 0;
            for (Future<Integer> resultado : resultados) {
                int estado = resultado.get(15, TimeUnit.SECONDS);
                if (estado == 201) creadas++;
                else if (estado == 409) conflictos++;
                else fail("Estado HTTP inesperado: " + estado);
            }
            assertEquals(1, creadas);
            assertEquals(99, conflictos);
        } finally { pool.shutdownNow(); }
    }

    @Test void crearConfirmarYReintentarMantieneLaMismaReserva() throws Exception {
        var creada = enviar("POST", "/api/reservas", "{\"viajeId\":\"LIM-CAJ-01\",\"asiento\":6,\"cliente\":\"Ana\"}");
        assertEquals(201, creada.statusCode());
        String id = json.readTree(creada.body()).get("id").asText();
        var primera = enviar("POST", "/api/reservas/" + id + "/confirmacion", null);
        var segunda = enviar("POST", "/api/reservas/" + id + "/confirmacion", null);
        assertEquals(200, primera.statusCode());
        assertEquals(json.readTree(primera.body()), json.readTree(segunda.body()));
        assertEquals("CONFIRMADA", json.readTree(primera.body()).get("estado").asText());
        assertEquals(409, enviar("DELETE", "/api/reservas/" + id, null).statusCode());
    }

    @Test void losErroresDelClienteTienenEstadosHttpClaros() throws Exception {
        assertEquals(400, enviar("POST", "/api/reservas", "{\"asiento\":1,\"cliente\":\"Ana\"}").statusCode());
        assertEquals(400, enviar("POST", "/api/reservas", "{no es json}").statusCode());
        assertEquals(400, enviar("GET", "/api/reservas/no-es-uuid", null).statusCode());
        assertEquals(404, enviar("GET", "/api/viajes/NO-EXISTE/asientos", null).statusCode());
    }

    @Test void opinionesSeGuardanYSeActualizanPorEmpresa() throws Exception {
        String clienteId=UUID.randomUUID().toString();
        String cuerpo="{\"clienteId\":\""+clienteId+"\",\"autor\":\"Ana\",\"estrellas\":5,\"comentario\":\"Buen viaje\"}";
        var creada=enviar("POST","/api/empresas/brisa/opiniones",cuerpo);
        assertEquals(200,creada.statusCode());
        assertEquals(1,json.readTree(creada.body()).get("total").asInt());
        var editada=enviar("POST","/api/empresas/brisa/opiniones",cuerpo.replace("\"estrellas\":5","\"estrellas\":4"));
        assertEquals(1,json.readTree(editada.body()).get("total").asInt());
        assertEquals(4.0,json.readTree(editada.body()).get("promedio").asDouble());
        var empresas=json.readTree(enviar("GET","/api/empresas",null).body());
        assertEquals(3,empresas.size());
        assertEquals(4.0,empresas.get(0).get("promedio").asDouble());
    }

    @Test void apiRechazaEstrellasDecimalesYEmpresasDesconocidas() throws Exception {
        String cuerpo="{\"clienteId\":\""+UUID.randomUUID()+"\",\"autor\":\"Ana\",\"estrellas\":4.5,\"comentario\":\"\"}";
        assertEquals(400,enviar("POST","/api/empresas/brisa/opiniones",cuerpo).statusCode());
        assertEquals(404,enviar("GET","/api/empresas/no-existe/opiniones",null).statusCode());
    }

    @Test void elLaboratorioEstaSeparadoDeLaInterfazDeViajeros() throws Exception {
        String home=enviar("GET","/",null).body();
        assertFalse(home.contains("Inventario en memoria"));
        assertFalse(home.contains("Actividad del servidor"));
        assertTrue(home.contains("Opiniones de viajeros"));
        assertTrue(home.contains("route-map"));
        assertEquals(200,enviar("GET","/laboratorio.html",null).statusCode());
    }

    @Test void lasSeisDemostracionesSeEjecutanPorHttpConEvidencia() throws Exception {
        var estado = json.readTree(enviar("GET", "/api/laboratorio", null).body());
        assertEquals("0.5.0", estado.get("version").asText());
        assertEquals(6, estado.get("escenarios").size());
        Set<String> ids = new HashSet<>();
        for (String caso : List.of("reservas", "deadlock", "pool", "semaforo", "embarque", "cola")) {
            var respuesta = enviar("POST", "/api/laboratorio/" + caso, null);
            assertEquals(200, respuesta.statusCode(), respuesta.body());
            var resultado = json.readTree(respuesta.body());
            assertTrue(resultado.get("correcto").asBoolean(), respuesta.body());
            assertEquals(caso, resultado.get("escenario").asText());
            assertTrue(resultado.get("eventos").size() > 0);
            assertTrue(ids.add(resultado.get("id").asText()));
        }
        assertEquals(404, enviar("POST", "/api/laboratorio/desconocido", null).statusCode());
    }

    @Test void elLaboratorioNoModificaLasReservasDeLosViajeros() throws Exception {
        var respuesta = enviar("POST", "/api/reservas", "{\"viajeId\":\"LIM-CAJ-01\",\"asiento\":7,\"cliente\":\"Reserva independiente\"}");
        assertEquals(201, respuesta.statusCode());
        var original = json.readTree(respuesta.body());
        String id = original.get("id").asText();
        try {
            assertEquals(200, enviar("POST", "/api/laboratorio/reservas", null).statusCode());
            assertEquals(original, json.readTree(enviar("GET", "/api/reservas/" + id, null).body()));
        } finally { assertEquals(200, enviar("DELETE", "/api/reservas/" + id, null).statusCode()); }
    }

    @Test void elServidorSigueAtendiendoDespuesDeLaDemostracionDeDeadlock() throws Exception {
        var resultado = enviar("POST", "/api/laboratorio/deadlock", null);
        assertEquals(200, resultado.statusCode());
        assertTrue(json.readTree(resultado.body()).get("correcto").asBoolean());
        assertEquals(200, enviar("GET", "/hola", null).statusCode());
        var creada = enviar("POST", "/api/reservas", "{\"viajeId\":\"LIM-CAJ-01\",\"asiento\":9,\"cliente\":\"Despues del laboratorio\"}");
        assertEquals(201, creada.statusCode());
        String id = json.readTree(creada.body()).get("id").asText();
        assertEquals(200, enviar("POST", "/api/reservas/" + id + "/confirmacion", null).statusCode());
        var metricas = json.readTree(enviar("GET", "/api/metricas", null).body());
        assertEquals(3, metricas.get("limitePagos").asInt());
    }
}
