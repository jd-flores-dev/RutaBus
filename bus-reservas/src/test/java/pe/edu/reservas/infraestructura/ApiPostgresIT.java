package pe.edu.reservas.infraestructura;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** La aplicacion completa con el perfil "postgres": Flyway, catalogo, inventario y API reales. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"reservas.demora-pago-ms=0", "reservas.retencion-segundos=120"})
@ActiveProfiles("postgres")
@DirtiesContext // Cierra la app al terminar: las demas *IT reinician el esquema que ella usa.
class ApiPostgresIT {
    @LocalServerPort int puerto;
    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    final ObjectMapper json = new ObjectMapper();

    @BeforeAll static void baseVacia() { PostgresDePrueba.reiniciarEsquema(); }

    @DynamicPropertySource static void base(DynamicPropertyRegistry propiedades) {
        propiedades.add("spring.datasource.url", PostgresDePrueba::url);
        propiedades.add("spring.datasource.username", PostgresDePrueba::usuario);
        propiedades.add("spring.datasource.password", PostgresDePrueba::clave);
    }

    HttpResponse<String> enviar(String metodo, String ruta, String cuerpo) throws Exception {
        var solicitud = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + ruta))
            .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
            .method(metodo, cuerpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(cuerpo))
            .build();
        return http.send(solicitud, HttpResponse.BodyHandlers.ofString());
    }

    static String reserva(String viaje, int asiento, String cliente) {
        return "{\"viajeId\":\"" + viaje + "\",\"asiento\":" + asiento + ",\"cliente\":\"" + cliente + "\"}";
    }

    @Test void elCatalogoSaleDeLaBaseCompartida() throws Exception {
        var viajes = json.readTree(enviar("GET", "/api/viajes", null).body());
        assertEquals(504, viajes.size());
        assertEquals(48, json.readTree(enviar("GET", "/api/viajes/LIM-ICA-01/asientos", null).body()).size());
    }

    @Test void retenerConfirmarYReintentarPorHttp() throws Exception {
        var creada = enviar("POST", "/api/reservas", reserva("LIM-CAJ-01", 9, "Ana"));
        assertEquals(201, creada.statusCode());
        String id = json.readTree(creada.body()).get("id").asText();
        assertEquals("RETENIDA", json.readTree(enviar("GET", "/api/reservas/" + id, null).body()).get("estado").asText());

        var confirmada = enviar("POST", "/api/reservas/" + id + "/confirmacion", null);
        assertEquals(200, confirmada.statusCode());
        assertEquals("CONFIRMADA", json.readTree(confirmada.body()).get("estado").asText());
        assertEquals(confirmada.body(), enviar("POST", "/api/reservas/" + id + "/confirmacion", null).body());

        assertEquals(409, enviar("POST", "/api/reservas", reserva("LIM-CAJ-01", 9, "Luis")).statusCode());
        assertEquals(409, enviar("DELETE", "/api/reservas/" + id, null).statusCode());
        JsonNode asiento9 = json.readTree(enviar("GET", "/api/viajes/LIM-CAJ-01/asientos", null).body()).get(8);
        assertEquals("VENDIDO", asiento9.get("estado").asText());
        assertEquals(404, enviar("GET", "/api/reservas/" + UUID.randomUUID(), null).statusCode());
    }

    @Test void opinionesSeGuardanEnLaBaseYSeActualizanPorEmpresa() throws Exception {
        String clienteId = UUID.randomUUID().toString();
        String cuerpo = "{\"clienteId\":\"" + clienteId + "\",\"autor\":\"Ana\",\"estrellas\":5,\"comentario\":\"Buen viaje\"}";
        var creada = enviar("POST", "/api/empresas/costa/opiniones", cuerpo);
        assertEquals(200, creada.statusCode());
        assertEquals(1, json.readTree(creada.body()).get("total").asInt());
        var editada = enviar("POST", "/api/empresas/costa/opiniones", cuerpo.replace("\"estrellas\":5", "\"estrellas\":4"));
        assertEquals(1, json.readTree(editada.body()).get("total").asInt());
        assertEquals(4.0, json.readTree(editada.body()).get("promedio").asDouble());
        var empresas = json.readTree(enviar("GET", "/api/empresas", null).body());
        assertEquals(3, empresas.size());
        assertEquals(400, enviar("POST", "/api/empresas/costa/opiniones", cuerpo.replace("\"estrellas\":5", "\"estrellas\":4.5")).statusCode());
        assertEquals(404, enviar("GET", "/api/empresas/no-existe/opiniones", null).statusCode());
    }

    @Test void cienSolicitudesHttpSoloCreanUnaReserva() throws Exception {
        ExecutorService hilos = Executors.newFixedThreadPool(32);
        CountDownLatch inicio = new CountDownLatch(1);
        try {
            List<Future<Integer>> estados = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                final int n = i;
                estados.add(hilos.submit(() -> {
                    inicio.await(10, TimeUnit.SECONDS);
                    return enviar("POST", "/api/reservas", reserva("LIM-ICA-01", 20, "Prueba-" + n)).statusCode();
                }));
            }
            inicio.countDown();
            Map<Integer, Integer> conteo = new TreeMap<>();
            for (Future<Integer> e : estados) conteo.merge(e.get(60, TimeUnit.SECONDS), 1, Integer::sum);
            assertEquals(Map.of(201, 1, 409, 99), conteo);
        } finally { hilos.shutdownNow(); }
    }
}
