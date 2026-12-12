package pe.edu.rutabus.cliente.red;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** El protocolo de una conexion, contra un servidor TCP de prueba. */
class ConexionServidorTest {
    private static final Duration ESPERA = Duration.ofSeconds(3);

    private ServidorFalso servidor;
    private ConexionServidor conexion;
    private final BlockingQueue<JsonNode> avisos = new LinkedBlockingQueue<>();
    private final AtomicInteger cierres = new AtomicInteger();

    private ConexionServidor conectar() throws Exception {
        conexion = new ConexionServidor("127.0.0.1", servidor.puerto(), Duration.ofSeconds(2), Duration.ofSeconds(10),
            new ConexionServidor.Oyente() {
                @Override public void aviso(JsonNode mensaje) { avisos.add(mensaje); }
                @Override public void cerrada(String motivo) { cierres.incrementAndGet(); }
            });
        return conexion;
    }

    @AfterEach void cerrar() {
        if (conexion != null) conexion.close();
        if (servidor != null) servidor.close();
    }

    @Test void cadaRespuestaLlegaASuPedidoAunqueHayaAvisosIntercalados() throws Exception {
        servidor = new ServidorFalso(0, "falso", (s, p) -> List.of(
            ServidorFalso.cambio("V1", 1, "RETENIDO"),
            ServidorFalso.cambio("V1", 2, "VENDIDO"),
            ServidorFalso.ok(p, Map.of("instancia", "falso-1", "protocolo", 1))));
        JsonNode hola = conectar().pedir(ConexionServidor.pedido("HOLA"), ESPERA);

        assertEquals("falso-1", hola.path("instancia").asText());
        JsonNode primero = avisos.poll(1, TimeUnit.SECONDS), segundo = avisos.poll(1, TimeUnit.SECONDS);
        assertEquals(1, primero.path("asiento").asInt(), "los avisos llegan en el orden en que se enviaron");
        assertEquals(2, segundo.path("asiento").asInt());
        assertTrue(servidor.recibidos.peek().path("id").asText().startsWith("c"), "cada pedido lleva su id");
    }

    @Test void pedidosDesdeVariosHilosRecibenCadaUnoSuRespuesta() throws Exception {
        // El servidor contesta repitiendo el asiento pedido: si las respuestas se cruzaran, se notaria.
        servidor = new ServidorFalso(0, "falso", (s, p) -> List.of(ServidorFalso.ok(p, Map.of("asiento", p.path("asiento").asInt()))));
        conectar();
        ExecutorService hilos = Executors.newFixedThreadPool(8);
        List<Future<Integer>> futuros = new ArrayList<>();
        for (int i = 1; i <= 40; i++) {
            int asiento = i;
            futuros.add(hilos.submit(() -> conexion.pedir(ConexionServidor.pedido("ASIENTOS").put("asiento", asiento), ESPERA)
                .path("asiento").asInt()));
        }
        for (int i = 0; i < futuros.size(); i++) assertEquals(i + 1, futuros.get(i).get(5, TimeUnit.SECONDS));
        hilos.shutdownNow();
    }

    @Test void contestaPongACadaPingDelServidor() throws Exception {
        servidor = new ServidorFalso(0, "falso", (s, p) -> List.of());
        conectar();
        esperarConectado();
        servidor.difundir("{\"tipo\":\"PING\"}");
        assertNotNull(servidor.esperarComando("PONG", ESPERA));
        assertTrue(avisos.isEmpty(), "el PING no se entrega a la interfaz");
    }

    @Test void unPedidoSinRespuestaTerminaPorTiempo() throws Exception {
        servidor = new ServidorFalso(0, "falso", (s, p) -> List.of()); // Nunca contesta.
        conectar();
        long inicio = System.nanoTime();
        ErrorServidor e = assertThrows(ErrorServidor.class,
            () -> conexion.pedir(ConexionServidor.pedido("VIAJES"), Duration.ofMillis(300)));
        assertEquals(ErrorServidor.SIN_RESPUESTA, e.codigo());
        assertTrue(Duration.ofNanos(System.nanoTime() - inicio).toMillis() < 2000);
        assertTrue(conexion.abierta(), "la conexion sigue abierta: solo vencio ese pedido");
    }

    @Test void unErrorDelServidorLlegaConSuCodigo() throws Exception {
        servidor = new ServidorFalso(0, "falso", (s, p) -> List.of(ServidorFalso.error(p, "CONFLICTO", "Asiento ocupado")));
        conectar();
        ErrorServidor e = assertThrows(ErrorServidor.class, () -> conexion.pedir(
            ConexionServidor.pedido("RETENER").put("viajeId", "V1").put("asiento", 3).put("cliente", "Ana"), ESPERA));
        assertEquals("CONFLICTO", e.codigo());
        assertEquals("Asiento ocupado", e.getMessage());
    }

    @Test void siElServidorCierraFallanLosPendientesYSeAvisaUnaSolaVez() throws Exception {
        servidor = new ServidorFalso(0, "falso", (s, p) -> List.of());
        conectar();
        CompletableFuture<JsonNode> pendiente = conexion.enviar(ConexionServidor.pedido("CONFIRMAR"));
        servidor.esperarComando("CONFIRMAR", ESPERA);
        servidor.close();

        ExecutionException e = assertThrows(ExecutionException.class, () -> pendiente.get(3, TimeUnit.SECONDS));
        assertEquals(ErrorServidor.INALCANZABLE, ((ErrorServidor) e.getCause()).codigo());
        conexion.close(); // Cerrar otra vez no vuelve a avisar.
        assertEquals(1, cierres.get());
        assertFalse(conexion.abierta());
    }

    private void esperarConectado() throws InterruptedException {
        long limite = System.currentTimeMillis() + 2000;
        while (servidor.conectados() == 0 && System.currentTimeMillis() < limite) Thread.sleep(10);
    }
}
