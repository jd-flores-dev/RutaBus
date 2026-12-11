package pe.edu.rutabus.cliente.modelo;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El mapa que dibuja la interfaz, sin abrir ventanas. */
class MapaAsientosTest {
    private static final Reserva MIA = new Reserva(UUID.randomUUID(), "V1", 3, "Ana", "RETENIDA", Instant.now().plusSeconds(60));

    @Test void seConstruyeDesdeLaFotoDelServidor() throws Exception {
        MapaAsientos mapa = MapaAsientos.desde("V1", new ObjectMapper().readTree("""
            [{"numero":1,"estado":"DISPONIBLE","venceEn":null},
             {"numero":2,"estado":"RETENIDO","venceEn":"2026-12-11T20:00:00Z"},
             {"numero":3,"estado":"VENDIDO","venceEn":null}]"""));
        assertEquals(3, mapa.capacidad());
        assertEquals("RETENIDO", mapa.estado(2));
        assertEquals(Instant.parse("2026-12-11T20:00:00Z"), mapa.venceEn(2));
        assertEquals(1, mapa.disponibles());
    }

    @Test void aplicarElMismoAvisoDosVecesDejaElMismoResultado() {
        MapaAsientos mapa = new MapaAsientos("V1", 4);
        assertTrue(mapa.aplicar("V1", 2, "VENDIDO", null));
        assertTrue(mapa.aplicar("V1", 2, "VENDIDO", null));
        assertEquals("VENDIDO", mapa.estado(2));
        assertEquals(3, mapa.disponibles());
    }

    @Test void ignoraAvisosDeOtroViajeODeAsientosQueNoExisten() {
        MapaAsientos mapa = new MapaAsientos("V1", 4);
        assertFalse(mapa.aplicar("V2", 1, "VENDIDO", null));
        assertFalse(mapa.aplicar("V1", 0, "VENDIDO", null));
        assertFalse(mapa.aplicar("V1", 5, "VENDIDO", null));
        assertEquals(4, mapa.disponibles());
    }

    @Test void distingueLosCincoEstadosVisibles() {
        MapaAsientos mapa = new MapaAsientos("V1", 5);
        mapa.aplicar("V1", 3, "RETENIDO", MIA.venceEn());
        mapa.aplicar("V1", 4, "RETENIDO", MIA.venceEn());
        mapa.aplicar("V1", 5, "VENDIDO", null);

        assertEquals(EstadoVisible.DISPONIBLE, mapa.visible(1, 2, MIA));
        assertEquals(EstadoVisible.SELECCIONADO, mapa.visible(2, 2, MIA));
        assertEquals(EstadoVisible.PROPIO, mapa.visible(3, 2, MIA));
        assertEquals(EstadoVisible.APARTADO, mapa.visible(4, 2, MIA));
        assertEquals(EstadoVisible.VENDIDO, mapa.visible(5, 2, MIA));
        // Una reserva ya confirmada o de otro viaje no convierte el asiento en "propio".
        Reserva confirmada = new Reserva(MIA.id(), "V1", 3, "Ana", "CONFIRMADA", null);
        assertEquals(EstadoVisible.APARTADO, mapa.visible(3, null, confirmada));
        assertEquals(EstadoVisible.APARTADO, mapa.visible(3, null, null));
    }
}
