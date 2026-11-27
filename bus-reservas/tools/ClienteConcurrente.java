import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/**
 * Proceso cliente independiente. Se ejecuta con JDK 17 sin Maven:
 * java tools/ClienteConcurrente.java [url] [viaje] [asiento] [solicitudes]
 * Solo cancela al terminar la reserva que haya creado ESTA prueba.
 */
public class ClienteConcurrente {
    record Resultado(int estado, String cuerpo, long nanos, String instancia) {}

    public static void main(String[] args) throws Exception {
        String base = args.length > 0 ? args[0].replaceAll("/+$", "") : "http://127.0.0.1:8080";
        String viaje = args.length > 1 ? args[1] : "LIM-ICA-01";
        int asiento = args.length > 2 ? Integer.parseInt(args[2]) : 20;
        int cantidad = args.length > 3 ? Integer.parseInt(args[3]) : 100;
        if (!viaje.matches("[A-Za-z0-9-]{1,40}") || asiento < 1 || asiento > 80 || cantidad < 2 || cantidad > 500) {
            throw new IllegalArgumentException("Usa viaje valido, asiento positivo hasta 80 y 2-500 solicitudes.");
        }
        URI servidor = URI.create(base);
        if (!("http".equals(servidor.getScheme()) || "https".equals(servidor.getScheme()))) {
            throw new IllegalArgumentException("La URL debe comenzar por http:// o https://");
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1).build();
        try {
            var hola = http.send(HttpRequest.newBuilder(URI.create(base + "/hola"))
                .timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (hola.statusCode() != 200) throw new IllegalStateException("/hola no responde correctamente.");
            System.out.println("Servidor encontrado: " + base);
        } catch (Exception e) {
            System.err.println("No se pudo conectar. Inicia primero INICIAR.bat y conserva esa terminal abierta.");
            System.exit(2);
        }

        int trabajadores = Math.min(16, cantidad);
        ExecutorService pool = Executors.newFixedThreadPool(trabajadores);
        CountDownLatch preparados = new CountDownLatch(trabajadores);
        CountDownLatch inicio = new CountDownLatch(1);
        CountDownLatch fin = new CountDownLatch(cantidad);
        List<Future<Resultado>> tareas = new ArrayList<>();
        long inicioGlobal = System.nanoTime();
        try {
            for (int i = 1; i <= cantidad; i++) {
                final int n = i;
                tareas.add(pool.submit(() -> {
                    preparados.countDown();
                    long t = 0;
                    try {
                        if (!inicio.await(10, TimeUnit.SECONDS)) throw new TimeoutException();
                        String body = "{\"viajeId\":\"" + viaje + "\",\"asiento\":" + asiento
                            + ",\"cliente\":\"Prueba-" + n + "\"}";
                        HttpRequest solicitud = HttpRequest.newBuilder(URI.create(base + "/api/reservas"))
                            .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
                        t = System.nanoTime();
                        var respuesta = http.send(solicitud, HttpResponse.BodyHandlers.ofString());
                        // Detras de Nginx, X-Instancia dice que servidor atendio esta solicitud.
                        String instancia = respuesta.headers().firstValue("X-Instancia").orElse("sin cabecera");
                        return new Resultado(respuesta.statusCode(), respuesta.body(), System.nanoTime() - t, instancia);
                    } catch (Exception e) {
                        if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                        return new Resultado(0, e.getClass().getSimpleName(), t == 0 ? 0 : System.nanoTime() - t, "sin respuesta");
                    } finally { fin.countDown(); }
                }));
            }
            if (!preparados.await(10, TimeUnit.SECONDS)) throw new TimeoutException("Los clientes no iniciaron.");
            System.out.println("Enviando " + cantidad + " solicitudes con " + trabajadores + " trabajadores cliente.");
            System.out.println("Viaje=" + viaje + ", asiento=" + asiento + ". El inicio se coordina; no es simultaneidad exacta.");
            inicioGlobal = System.nanoTime();
            inicio.countDown();
            if (!fin.await(90, TimeUnit.SECONDS)) throw new TimeoutException("La prueba excedio 90 segundos.");
            long total = System.nanoTime() - inicioGlobal;
            int exitos = 0, conflictos = 0, otros = 0;
            List<Long> latencias = new ArrayList<>();
            List<UUID> creadas = new ArrayList<>();
            Map<String, Integer> porInstancia = new TreeMap<>();
            Pattern patron = Pattern.compile("\"id\"\\s*:\\s*\"([a-f0-9-]{36})\"");
            for (Future<Resultado> tarea : tareas) {
                Resultado resultado = tarea.get();
                latencias.add(resultado.nanos());
                porInstancia.merge(resultado.instancia(), 1, Integer::sum);
                if (resultado.estado() == 201) {
                    exitos++;
                    Matcher matcher = patron.matcher(resultado.cuerpo());
                    if (matcher.find()) creadas.add(UUID.fromString(matcher.group(1)));
                } else if (resultado.estado() == 409) conflictos++;
                else otros++;
            }
            Collections.sort(latencias);
            double media = latencias.stream().mapToLong(Long::longValue).average().orElse(0) / 1_000_000.0;
            double p95 = latencias.get(Math.max(0, (int)Math.ceil(cantidad * .95) - 1)) / 1_000_000.0;
            String texto = String.format(Locale.ROOT,
                "Fecha: %s%nServidor: %s%nViaje: %s | Asiento: %d%nSolicitudes: %d | Trabajadores cliente: %d%n"
                + "Retenciones creadas (201): %d%nConflictos (409): %d%nOtros errores: %d%n"
                + "Tiempo del lote: %.2f ms%nLatencia media: %.2f ms%nLatencia p95: %.2f ms%n"
                + "Respuestas por segundo: %.2f (incluye conflictos; NO son ventas por segundo)%n"
                + "Atendidas por instancia: %s%n",
                Instant.now(), base, viaje, asiento, cantidad, trabajadores, exitos, conflictos, otros,
                total / 1_000_000.0, media, p95, cantidad / (total / 1_000_000_000.0), porInstancia);
            String veredicto = exitos == 1 && conflictos == cantidad - 1 && otros == 0
                ? "RESULTADO: una retencion y ninguna duplicada en esta prueba."
                : exitos == 0 && conflictos == cantidad
                ? "RESULTADO NO CONCLUYENTE: el asiento ya estaba ocupado. Prueba otro asiento libre."
                : "REVISAR: se encontraron errores o un resultado distinto del esperado.";
            System.out.print(texto);
            System.out.println(veredicto);
            for (UUID id : creadas) {
                var cancelacion = http.send(HttpRequest.newBuilder(URI.create(base + "/api/reservas/" + id))
                    .timeout(Duration.ofSeconds(10)).DELETE().build(), HttpResponse.BodyHandlers.ofString());
                System.out.println("Limpieza de la retencion de prueba " + id + ": HTTP " + cancelacion.statusCode());
            }
            Path evidencias = Path.of("evidencias"); Files.createDirectories(evidencias);
            String nombre = "concurrencia-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").format(LocalDateTime.now()) + ".txt";
            Path archivo = evidencias.resolve(nombre);
            Files.writeString(archivo, texto + veredicto + System.lineSeparator(), StandardCharsets.UTF_8);
            System.out.println("Evidencia: " + archivo.toAbsolutePath());
            if (exitos != 1 || conflictos != cantidad - 1 || otros != 0) System.exit(1);
        } finally { inicio.countDown(); pool.shutdownNow(); }
    }
}
