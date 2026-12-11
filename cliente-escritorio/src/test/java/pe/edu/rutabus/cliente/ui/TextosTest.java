package pe.edu.rutabus.cliente.ui;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import pe.edu.rutabus.cliente.red.ErrorServidor;
import pe.edu.rutabus.cliente.ui.Textos.Operacion;

/** Cada error del protocolo se convierte en un mensaje claro para el usuario. */
class TextosTest {
    private static String texto(String codigo, Operacion operacion) {
        return Textos.error(new ErrorServidor(codigo, "detalle"), operacion);
    }

    @Test void mensajesClarosParaCadaCodigo() {
        assertTrue(texto("CONFLICTO", Operacion.APARTAR).contains("apartado por otro pasajero"));
        assertTrue(texto("CONFLICTO", Operacion.CONFIRMAR).contains("ya no está vigente"));
        assertTrue(texto("SATURADO", Operacion.CONFIRMAR).contains("saturado"));
        assertTrue(texto("BD_NO_DISPONIBLE", Operacion.APARTAR).contains("base de datos"));
        assertTrue(texto(ErrorServidor.INALCANZABLE, Operacion.OTRA).contains("No hay conexión"));
        assertTrue(texto(ErrorServidor.SIN_RESPUESTA, Operacion.OTRA).contains("no respondió a tiempo"));
        assertTrue(texto("RARO", Operacion.OTRA).contains("RARO"), "un codigo nuevo se muestra tal cual");
    }

    @Test void relojEnMinutosYSegundos() {
        assertEquals("2:05", Textos.reloj(125));
        assertEquals("0:09", Textos.reloj(9));
    }
}
