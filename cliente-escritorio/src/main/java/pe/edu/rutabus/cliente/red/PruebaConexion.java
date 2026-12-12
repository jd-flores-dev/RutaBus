package pe.edu.rutabus.cliente.red;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;

/**
 * "Probar conexion": comprueba POR SEPARADO los dos puertos del servidor, para que un firewall
 * que bloquea solo uno se note enseguida.
 * - Web y API REST (8080): GET /hola.
 * - Sockets TCP (5000): HOLA.
 */
public final class PruebaConexion {
    public record Resultado(boolean correcto, String detalle) {}

    private PruebaConexion() {}

    public static Resultado web(String servidor, int puerto) {
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(
                    URI.create("http://" + servidor + ":" + puerto + "/hola")).timeout(Duration.ofSeconds(5)).build(),
                HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) return new Resultado(false, "respondió con el código HTTP " + r.statusCode());
            JsonNode hola = ConexionServidor.JSON.readTree(r.body());
            return new Resultado(true, "responde " + hola.path("instancia").asText("?")
                + " (versión " + hola.path("version").asText("?") + ")");
        } catch (IllegalArgumentException e) {
            return new Resultado(false, "la dirección no es válida");
        } catch (HttpConnectTimeoutException e) {
            return new Resultado(false, "no contesta: revisa la IP, que estén en la misma red y el firewall");
        } catch (HttpTimeoutException e) {
            return new Resultado(false, "conectó, pero no respondió a tiempo");
        } catch (ConnectException e) {
            // HttpClient envuelve aqui tambien el nombre que no existe (UnresolvedAddressException).
            for (Throwable c = e.getCause(); c != null; c = c.getCause()) {
                if (c instanceof java.nio.channels.UnresolvedAddressException || c instanceof java.net.UnknownHostException) {
                    return new Resultado(false, "no se encontró el servidor: revisa el nombre o la IP");
                }
            }
            return new Resultado(false, "conexión rechazada: el puerto está cerrado o bloqueado");
        } catch (IOException e) {
            return new Resultado(false, ClienteRutaBus.describir(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Resultado(false, "interrumpido");
        }
    }

    public static Resultado sockets(String servidor, int puerto) {
        ConexionServidor.Oyente nadie = new ConexionServidor.Oyente() {
            @Override public void aviso(JsonNode mensaje) { }
            @Override public void cerrada(String motivo) { }
        };
        try (ConexionServidor conexion = new ConexionServidor(servidor, puerto, Duration.ofSeconds(4),
                Duration.ofSeconds(10), nadie)) {
            JsonNode hola = conexion.pedir(ConexionServidor.pedido("HOLA"), Duration.ofSeconds(5));
            conexion.enviar(ConexionServidor.pedido("SALIR"));
            return new Resultado(true, "responde " + hola.path("instancia").asText("?")
                + " (protocolo " + hola.path("protocolo").asText("?") + ")");
        } catch (java.net.SocketTimeoutException e) {
            return new Resultado(false, "no contesta: revisa la IP, que estén en la misma red y el firewall");
        } catch (IOException e) {
            return new Resultado(false, ClienteRutaBus.describir(e));
        } catch (ErrorServidor e) {
            return new Resultado(false, e.codigo().equals(ErrorServidor.INALCANZABLE)
                ? "aceptó la conexión pero la cerró (servidor saturado o apagándose)" : e.getMessage());
        }
    }
}
