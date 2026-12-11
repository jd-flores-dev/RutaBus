package pe.edu.reservas.sockets;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.net.ServerSocket;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pe.edu.reservas.aplicacion.ServicioReservas;
import pe.edu.reservas.infraestructura.InventarioEnMemoria;

/**
 * Limites del servidor con valores pequenos para que las pruebas sean rapidas: 2 conexiones,
 * PING cada 200 ms, 800 ms sin actividad y retenciones de 1 s. Sin Spring: las piezas se
 * arman a mano, igual que en ConfigSockets.
 */
class ServidorSocketsLimitesTest {
    InventarioEnMemoria inventario;
    ServidorSockets servidor;

    @BeforeEach void arrancar() {
        MensajesSockets mensajes = new MensajesSockets(JsonMapper.builder().findAndAddModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build());
        Suscripciones suscripciones = new Suscripciones(mensajes);
        inventario = new InventarioEnMemoria(Clock.systemUTC(), Duration.ofSeconds(1), suscripciones);
        ServicioReservas servicio = new ServicioReservas(inventario, 3, Duration.ZERO);
        servidor = new ServidorSockets(new ServidorSockets.Opciones("127.0.0.1", 0, 2, 16,
                Duration.ofMillis(200), Duration.ofMillis(800), 8192),
            new ProtocoloSockets(servicio, suscripciones, mensajes, "limites"), suscripciones, mensajes);
        servidor.start();
    }

    @AfterEach void detener() { servidor.stop(); }

    ClientePrueba conectar() throws Exception { return new ClientePrueba(servidor.puertoLocal()); }

    @Test void elSemaforoLimitaLasConexionesYDevuelveElCupoAlCerrar() throws Exception {
        try (ClientePrueba a = conectar(); ClientePrueba b = conectar()) {
            assertEquals("OK", a.pedir("{\"comando\":\"HOLA\"}").path("tipo").asText());
            assertEquals("OK", b.pedir("{\"comando\":\"HOLA\"}").path("tipo").asText());
            try (ClientePrueba tercero = conectar()) {
                JsonNode rechazo = tercero.esperarTipo("ERROR");
                assertEquals("SATURADO", rechazo.path("codigo").asText());
                assertTrue(tercero.cerradaPorElServidor(Duration.ofSeconds(3)));
            }
            assertEquals(1L, servidor.metricas().get("rechazadasPorLimite"));
            a.close();
            esperarHasta(() -> ((Number) servidor.metricas().get("conexionesActivas")).intValue() == 1);
            try (ClientePrueba otro = conectar()) {
                assertEquals("OK", otro.pedir("{\"comando\":\"HOLA\"}").path("tipo").asText(), "el cupo se libero");
            }
        }
    }

    @Test void pingPeriodicoYDesconexionDeUnClienteQueNoResponde() throws Exception {
        // El vivo contesta cada PING con PONG (ClientePrueba lo hace solo); el mudo no envia nada.
        try (ClientePrueba vivo = conectar(); ClientePrueba mudo = new ClientePrueba(servidor.puertoLocal(), false)) {
            long fin = System.nanoTime() + Duration.ofMillis(2000).toNanos();
            int pings = 0;
            while (System.nanoTime() < fin) {
                if (vivo.esperarTipo("PING", Duration.ofMillis(300)) != null) pings++;
            }
            assertTrue(pings >= 3, "el servidor envia PING periodicamente (" + pings + ")");
            assertTrue(mudo.cerradaPorElServidor(Duration.ofSeconds(1)), "sin actividad en 800 ms se cierra");
            assertEquals("OK", vivo.pedir("{\"comando\":\"HOLA\"}").path("tipo").asText(), "quien responde sigue conectado");
        }
    }

    @Test void elVencimientoDeUnaRetencionSeAvisa() throws Exception {
        try (ClientePrueba cliente = conectar()) {
            String viajeId = cliente.pedir("{\"comando\":\"VIAJES\"}").path("datos").get(0).path("id").asText();
            cliente.pedir("{\"comando\":\"SUSCRIBIR\",\"viajeId\":\"" + viajeId + "\"}");
            cliente.pedir("{\"comando\":\"RETENER\",\"viajeId\":\"" + viajeId + "\",\"asiento\":4,\"cliente\":\"Ana\"}");
            assertNotNull(cliente.esperarCambio(viajeId, 4, "RETENIDO"));
            Thread.sleep(1100);
            inventario.expirar(); // Lo que hace el expirador programado cada segundo.
            assertNotNull(cliente.esperarCambio(viajeId, 4, "DISPONIBLE"));
        }
    }

    @Test void alDetenerseDespideACadaClienteYLiberaElPuerto() throws Exception {
        int puerto = servidor.puertoLocal();
        try (ClientePrueba cliente = conectar()) {
            assertEquals("OK", cliente.pedir("{\"comando\":\"HOLA\"}").path("tipo").asText());
            servidor.stop();
            assertNotNull(cliente.esperarTipo("ADIOS", Duration.ofSeconds(3)));
            assertTrue(cliente.cerradaPorElServidor(Duration.ofSeconds(3)));
        }
        assertFalse(servidor.isRunning());
        try (ServerSocket libre = new ServerSocket(puerto)) {
            assertEquals(puerto, libre.getLocalPort(), "el puerto quedo libre");
        }
    }

    static void esperarHasta(java.util.function.BooleanSupplier condicion) throws InterruptedException {
        long fin = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condicion.getAsBoolean()) {
            if (System.nanoTime() > fin) fail("La condicion no se cumplio a tiempo");
            Thread.sleep(20);
        }
    }
}
