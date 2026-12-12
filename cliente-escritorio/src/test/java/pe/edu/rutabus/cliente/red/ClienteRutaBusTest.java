package pe.edu.rutabus.cliente.red;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import pe.edu.rutabus.cliente.modelo.MapaAsientos;
import pe.edu.rutabus.cliente.modelo.Reserva;

/** Reconexion, resuscripcion y fotos del mapa sin perder avisos. */
class ClienteRutaBusTest {
    private static final Duration ESPERA = Duration.ofSeconds(5);
    private static final ClienteRutaBus.Opciones RAPIDAS = new ClienteRutaBus.Opciones(Duration.ofSeconds(1),
        Duration.ofSeconds(5), Duration.ofSeconds(2), Duration.ofMillis(100), Duration.ofMillis(300));
    private static final String RESERVA = "0b6f3c2e-1f00-4c1e-9a55-3a2b1c0d9e8f";

    /** Lo que el cliente le cuenta a la interfaz, en orden. */
    private final BlockingQueue<Object> eventos = new LinkedBlockingQueue<>();
    private record Estado(ClienteRutaBus.Estado estado, String detalle) {}
    private record Aviso(String codigo, String mensaje) {}

    private ServidorFalso servidor;
    private ClienteRutaBus cliente;

    @AfterEach void cerrar() {
        if (cliente != null) cliente.cerrar();
        if (servidor != null) servidor.close();
    }

    /** Guion de un servidor sano: un viaje "V1" de 8 asientos. */
    private static List<String> normal(ServidorFalso s, JsonNode p) {
        return switch (p.path("comando").asText()) {
            case "HOLA" -> List.of(ServidorFalso.ok(p, Map.of("instancia", s.instancia, "protocolo", 1)));
            case "SUSCRIBIR" -> List.of(ServidorFalso.ok(p, Map.of("viajeId", "V1", "asientos", ServidorFalso.asientosLibres(8))));
            case "ASIENTOS" -> List.of(ServidorFalso.ok(p, ServidorFalso.asientosLibres(8)));
            case "RETENER", "CONSULTAR" -> List.of(ServidorFalso.ok(p, reserva("RETENIDA")));
            case "PONG" -> List.of();
            default -> List.of(ServidorFalso.ok(p, Map.of()));
        };
    }

    private static Map<String, Object> reserva(String estado) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", RESERVA);
        r.put("viajeId", "V1");
        r.put("asiento", 3);
        r.put("cliente", "Ana");
        r.put("estado", estado);
        r.put("venceEn", Instant.now().plusSeconds(60).toString());
        return r;
    }

    private ClienteRutaBus cliente(int puerto) {
        cliente = new ClienteRutaBus("127.0.0.1", puerto, RAPIDAS, new ClienteRutaBus.Oyente() {
            @Override public void estado(ClienteRutaBus.Estado estado, String detalle) { eventos.add(new Estado(estado, detalle)); }
            @Override public void cambioAsiento(String viajeId, int asiento, String estado, Instant venceEn) {
                eventos.add(viajeId + "#" + asiento + "=" + estado);
            }
            @Override public void mapaCompleto(MapaAsientos mapa) { eventos.add(mapa); }
            @Override public void reservaActualizada(Reserva reserva) { eventos.add(reserva); }
            @Override public void aviso(String codigo, String mensaje) { eventos.add(new Aviso(codigo, mensaje)); }
        });
        cliente.iniciar();
        return cliente;
    }

    @SuppressWarnings("unchecked")
    private <T> T esperar(Class<T> tipo, Predicate<T> condicion) throws InterruptedException {
        long limite = System.nanoTime() + ESPERA.toNanos();
        while (true) {
            Object e = eventos.poll(Math.max(0, limite - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (e == null) fail("No llego el evento esperado (" + tipo.getSimpleName() + ")");
            if (tipo.isInstance(e) && condicion.test((T) e)) return (T) e;
        }
    }

    private Estado esperarEstado(ClienteRutaBus.Estado estado) throws InterruptedException {
        return esperar(Estado.class, e -> e.estado() == estado);
    }

    @Test void siElServidorSeCaeReconectaSeVuelveASuscribirYConsultaSuReserva() throws Exception {
        servidor = new ServidorFalso(0, "falso-1", ClienteRutaBusTest::normal);
        int puerto = servidor.puerto();
        cliente(puerto);
        assertEquals("falso-1", esperarEstado(ClienteRutaBus.Estado.CONECTADO).detalle());
        cliente.mirar("V1");
        esperar(MapaAsientos.class, m -> m.viajeId().equals("V1"));
        Reserva r = cliente.retener("V1", 3, "Ana");
        assertEquals(UUID.fromString(RESERVA), r.id());

        servidor.close(); // Se cae el servidor (como un "docker compose stop").
        esperarEstado(ClienteRutaBus.Estado.RECONECTANDO);
        assertThrows(ErrorServidor.class, () -> cliente.viajes(), "sin conexion, las operaciones fallan enseguida");

        servidor = new ServidorFalso(puerto, "falso-2", ClienteRutaBusTest::normal); // Vuelve (otra instancia).
        assertNotNull(servidor.esperarComando("HOLA", ESPERA));
        assertEquals("V1", servidor.esperarComando("SUSCRIBIR", ESPERA).path("viajeId").asText());
        assertEquals(RESERVA, servidor.esperarComando("CONSULTAR", ESPERA).path("reservaId").asText());
        assertEquals("V1", esperar(MapaAsientos.class, m -> true).viajeId(), "llega el mapa al dia");
        assertTrue(esperar(Reserva.class, x -> true).retenida());
        assertEquals("falso-2", esperarEstado(ClienteRutaBus.Estado.CONECTADO).detalle());
        assertEquals("falso-2", cliente.instancia());
    }

    @Test void unAvisoQueLlegaAntesQueLaFotoNoSePierde() throws Exception {
        // El servidor suscribe, alguien aparta el asiento 2 y recien despues envia la foto (que no lo ve).
        servidor = new ServidorFalso(0, "falso", (s, p) -> p.path("comando").asText().equals("SUSCRIBIR")
            ? List.of(ServidorFalso.cambio("V1", 2, "RETENIDO"),
                      ServidorFalso.ok(p, Map.of("viajeId", "V1", "asientos", ServidorFalso.asientosLibres(8))))
            : normal(s, p));
        cliente(servidor.puerto());
        esperarEstado(ClienteRutaBus.Estado.CONECTADO);
        cliente.mirar("V1");

        MapaAsientos mapa = esperar(MapaAsientos.class, m -> true);
        assertEquals("RETENIDO", mapa.estado(2), "el aviso capturado se aplica sobre la foto");
        assertEquals("DISPONIBLE", mapa.estado(1));
    }

    @Test void losAvisosEnVivoLleganALaInterfazEnOrden() throws Exception {
        servidor = new ServidorFalso(0, "falso", ClienteRutaBusTest::normal);
        cliente(servidor.puerto());
        esperarEstado(ClienteRutaBus.Estado.CONECTADO);
        for (int n = 1; n <= 5; n++) servidor.difundir(ServidorFalso.cambio("V1", n, n % 2 == 0 ? "VENDIDO" : "RETENIDO"));
        for (int n = 1; n <= 5; n++) {
            assertEquals("V1#" + n + "=" + (n % 2 == 0 ? "VENDIDO" : "RETENIDO"), esperar(String.class, x -> true));
        }
    }

    @Test void resincronizarVuelveAPedirLosAsientos() throws Exception {
        servidor = new ServidorFalso(0, "falso", ClienteRutaBusTest::normal);
        cliente(servidor.puerto());
        esperarEstado(ClienteRutaBus.Estado.CONECTADO);
        cliente.mirar("V1");
        esperar(MapaAsientos.class, m -> true);

        servidor.difundir("{\"tipo\":\"RESINCRONIZAR\",\"viajeId\":\"V1\"}");
        assertEquals("V1", servidor.esperarComando("ASIENTOS", ESPERA).path("viajeId").asText());
        assertEquals("V1", esperar(MapaAsientos.class, m -> true).viajeId());
    }

    @Test void conElServidorApagadoSigueReintentandoYLoDice() throws Exception {
        int libre;
        try (ServerSocket s = new ServerSocket(0)) { libre = s.getLocalPort(); } // Un puerto donde nadie escucha.
        cliente(libre);
        Estado primero = esperarEstado(ClienteRutaBus.Estado.RECONECTANDO);
        assertTrue(primero.detalle().contains("conexión rechazada"), primero.detalle());
        esperarEstado(ClienteRutaBus.Estado.RECONECTANDO); // Reintenta solo.
        ErrorServidor e = assertThrows(ErrorServidor.class, () -> cliente.retener("V1", 1, "Ana"));
        assertEquals(ErrorServidor.INALCANZABLE, e.codigo());
    }

    @Test void unServidorSaturadoSeInformaYSeReintenta() throws Exception {
        // Como el servidor real sin permisos libres: una linea ERROR SATURADO (sin id) y cierra.
        servidor = new ServidorFalso(0, "falso", (s, p) -> {
            s.difundir("{\"tipo\":\"ERROR\",\"codigo\":\"SATURADO\",\"mensaje\":\"Demasiadas conexiones\"}");
            s.close();
            return List.of();
        });
        cliente(servidor.puerto());
        assertEquals("SATURADO", esperar(Aviso.class, a -> true).codigo());
        esperarEstado(ClienteRutaBus.Estado.RECONECTANDO);
    }
}
