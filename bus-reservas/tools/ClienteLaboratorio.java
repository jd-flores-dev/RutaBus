import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

/** Ejecuta las seis demostraciones por HTTP y conserva sus respuestas completas. */
public class ClienteLaboratorio {
    public static void main(String[] args) throws Exception {
        String base = args.length > 0 ? args[0].replaceAll("/+$", "") : "http://127.0.0.1:8080";
        URI servidor = URI.create(base);
        if (!("http".equals(servidor.getScheme()) || "https".equals(servidor.getScheme()))) {
            throw new IllegalArgumentException("La URL debe comenzar por http:// o https://");
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        List<String> resultados = new ArrayList<>();
        int correctas = 0;
        Pattern esperado = Pattern.compile("\"correcto\"\\s*:\\s*true");
        for (String escenario : List.of("reservas", "deadlock", "pool", "semaforo", "embarque", "cola")) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/api/laboratorio/" + escenario))
                .timeout(Duration.ofSeconds(20)).POST(HttpRequest.BodyPublishers.noBody()).build();
            HttpResponse<String> response;
            try { response = http.send(request, HttpResponse.BodyHandlers.ofString()); }
            catch (Exception e) {
                System.err.println("No se pudo contactar con el servidor. Inicia la aplicacion y conserva su ventana abierta.");
                throw e;
            }
            if (response.statusCode() != 200) {
                throw new IllegalStateException(escenario + ": HTTP " + response.statusCode() + " " + response.body());
            }
            boolean correcto = esperado.matcher(response.body()).find();
            if (correcto) correctas++;
            resultados.add(response.body());
            System.out.println(escenario + ": " + (correcto ? "RESULTADO ESPERADO" : "REVISAR"));
        }
        Path directorio = Path.of("evidencias"); Files.createDirectories(directorio);
        String nombre = "laboratorio-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").format(LocalDateTime.now()) + ".json";
        Path archivo = directorio.resolve(nombre);
        String reporte = "{\"version\":\"0.4.0\",\"exportadoEn\":\"" + Instant.now()
            + "\",\"resultados\":[" + String.join(",", resultados) + "]}";
        Files.writeString(archivo, reporte, StandardCharsets.UTF_8);
        System.out.println("Demostraciones verificadas: " + correctas + "/6");
        System.out.println("Evidencia completa: " + archivo.toAbsolutePath());
        if (correctas != 6) System.exit(1);
    }
}
