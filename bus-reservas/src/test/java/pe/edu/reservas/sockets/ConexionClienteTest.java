package pe.edu.reservas.sockets;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import pe.edu.reservas.dominio.Modelo.CambioAsiento;
import pe.edu.reservas.dominio.Modelo.EstadoAsiento;

/**
 * Productor-consumidor y backpressure de una conexion, sin red y sin esperas al azar: el
 * cliente "lento" es un flujo de salida que nunca avanza hasta que se cierra.
 */
class ConexionClienteTest {
    final MensajesSockets mensajes = new MensajesSockets(JsonMapper.builder().findAndAddModules()
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build());
    final ExecutorService escritores = Executors.newCachedThreadPool();

    @AfterEach void cerrar() { escritores.shutdownNow(); }

    /** Salida de un cliente que no lee: write() se queda bloqueado hasta close(). */
    static final class SalidaBloqueada extends OutputStream {
        final CountDownLatch cerrada = new CountDownLatch(1);
        @Override public void write(int b) throws IOException {
            try { cerrada.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            throw new IOException("socket cerrado");
        }
        @Override public void close() { cerrada.countDown(); }
    }

    ConexionCliente conexion(int numero, OutputStream salida, int capacidad, AtomicInteger cierres) {
        return conexion(numero, salida, capacidad, cierres, null);
    }

    /** Al cerrar cuenta el cierre y, como ServidorSockets, quita sus suscripciones. */
    ConexionCliente conexion(int numero, OutputStream salida, int capacidad, AtomicInteger cierres,
                             Suscripciones suscripciones) {
        return new ConexionCliente(numero, "prueba-" + numero, InputStream.nullInputStream(), salida, salida,
            capacidad, 8192, c -> {
                cierres.incrementAndGet();
                if (suscripciones != null) suscripciones.quitar(c);
            });
    }

    @Test void unClienteLentoSeDesconectaSinFrenarALosDemas() throws Exception {
        AtomicInteger cierresLenta = new AtomicInteger(), cierresRapida = new AtomicInteger();
        SalidaBloqueada salidaLenta = new SalidaBloqueada();
        ByteArrayOutputStream salidaRapida = new ByteArrayOutputStream();
        Suscripciones suscripciones = new Suscripciones(mensajes);
        ConexionCliente lenta = conexion(1, salidaLenta, 4, cierresLenta, suscripciones);
        ConexionCliente rapida = conexion(2, salidaRapida, 4, cierresRapida, suscripciones);
        suscripciones.suscribir("V1", lenta);
        suscripciones.suscribir("V1", rapida);
        escritores.execute(lenta::escribir);
        Future<?> escritorRapido = escritores.submit(rapida::escribir);

        long inicio = System.nanoTime();
        for (int i = 1; i <= 40; i++) {
            suscripciones.accept(new CambioAsiento("V1", i, EstadoAsiento.RETENIDO, Instant.now()));
            Thread.sleep(2); // Da tiempo al escritor rapido; el lento nunca avanza.
        }
        Duration duracion = Duration.ofNanos(System.nanoTime() - inicio);

        assertFalse(lenta.abierta(), "el cliente lento quedo desconectado");
        assertTrue(lenta.motivoCierre().startsWith("cliente lento"), lenta.motivoCierre());
        assertEquals(1, cierresLenta.get(), "su cupo y sus suscripciones se liberan una sola vez");
        assertEquals(1, suscripciones.suscriptores("V1"), "solo queda suscrito el rapido");
        assertTrue(duracion.toMillis() < 2000, "avisar nunca espero al cliente lento: " + duracion);

        rapida.despedir(mensajes.adios("fin"), "fin de la prueba");
        escritorRapido.get(5, TimeUnit.SECONDS);
        List<String> lineas = salidaRapida.toString(StandardCharsets.UTF_8).lines().toList();
        assertEquals(41, lineas.size(), "el rapido recibio los 40 avisos y la despedida");
        assertTrue(lineas.get(0).contains("\"asiento\":1"));
        assertTrue(lineas.get(39).contains("\"asiento\":40"), "en orden");
        assertEquals(1, cierresRapida.get());
    }

    @Test void despedirEnviaLoPendienteEnOrdenYLuegoCierra() throws Exception {
        AtomicInteger cierres = new AtomicInteger();
        ByteArrayOutputStream salida = new ByteArrayOutputStream();
        ConexionCliente c = conexion(3, salida, 10, cierres);
        for (int i = 0; i < 5; i++) assertTrue(c.enviar("{\"n\":" + i + "}"));
        c.despedir("{\"tipo\":\"ADIOS\"}", "prueba");
        assertFalse(c.enviar("{\"tarde\":true}"), "despues de despedirse no acepta mas");
        escritores.submit(c::escribir).get(5, TimeUnit.SECONDS);
        assertEquals(List.of("{\"n\":0}", "{\"n\":1}", "{\"n\":2}", "{\"n\":3}", "{\"n\":4}", "{\"tipo\":\"ADIOS\"}"),
            salida.toString(StandardCharsets.UTF_8).lines().toList());
        assertEquals(1, cierres.get());
        c.cerrar("otra vez");
        assertEquals(1, cierres.get(), "cerrar es idempotente");
    }

    @Test void leeLineasUtf8YDetectaUnaLineaDemasiadoLarga() {
        String entrada = "{\"comando\":\"HOLA\",\"cliente\":\"Ñandú\"}\r\n\n" + "x".repeat(200) + "\n";
        List<String> atendidas = new CopyOnWriteArrayList<>();
        AtomicInteger largas = new AtomicInteger();
        ConexionCliente c = new ConexionCliente(4, "prueba", new ByteArrayInputStream(entrada.getBytes(StandardCharsets.UTF_8)),
            OutputStream.nullOutputStream(), () -> { }, 10, 100, x -> { });
        c.leer((conexion, linea) -> atendidas.add(linea), conexion -> largas.incrementAndGet());
        assertEquals(List.of("{\"comando\":\"HOLA\",\"cliente\":\"Ñandú\"}"), atendidas, "sin \\r y sin lineas vacias");
        assertEquals(1, largas.get());
    }
}
