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
 * Carga sostenida para la prueba de tolerancia a fallos (scripts/prueba-failover.ps1).
 * java tools/CargaContinua.java [url] [usuarios] [segundos]
 *
 * Cada usuario virtual usa SU PROPIO viaje (no compiten entre si) y repite:
 * retener un asiento -> liberarlo. Se registra cada respuesta con su instante, estado e
 * instancia (cabecera X-Instancia), para ver que pasa cuando una instancia cae.
 */
public class CargaContinua {
    record Registro(long ms, String operacion, int estado, String instancia, long latenciaMs) {}

    static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"([a-f0-9-]{36})\"");
    static final Pattern VIAJE = Pattern.compile("\"id\"\\s*:\\s*\"(LIM-[A-Z0-9-]+)\"[^}]*?\"capacidad\"\\s*:\\s*(\\d+)");

    public static void main(String[] args) throws Exception {
        String base = args.length > 0 ? args[0].replaceAll("/+$", "") : "http://127.0.0.1:8080";
        int usuarios = args.length > 1 ? Integer.parseInt(args[1]) : 20;
        int segundos = args.length > 2 ? Integer.parseInt(args[2]) : 40;
        if (usuarios < 1 || usuarios > 200 || segundos < 5 || segundos > 600) {
            throw new IllegalArgumentException("Usa 1-200 usuarios y 5-600 segundos.");
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .version(HttpClient.Version.HTTP_1_1).build();

        // Un viaje distinto por usuario, tomado del catalogo del propio servidor.
        String catalogo = http.send(HttpRequest.newBuilder(URI.create(base + "/api/viajes"))
            .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString()).body();
        List<String[]> viajes = new ArrayList<>();
        Matcher m = VIAJE.matcher(catalogo);
        while (m.find()) viajes.add(new String[]{m.group(1), m.group(2)});
        if (viajes.size() < usuarios) throw new IllegalStateException("El catalogo tiene menos viajes que usuarios.");
        // Se usan viajes del final del catalogo para no tocar LIM-ICA-01, el de la prueba 1/99.
        Collections.reverse(viajes);

        ConcurrentLinkedQueue<Registro> registros = new ConcurrentLinkedQueue<>();
        long inicio = System.nanoTime();
        long fin = inicio + Duration.ofSeconds(segundos).toNanos();
        ExecutorService hilos = Executors.newFixedThreadPool(usuarios);
        System.out.printf("Carga: %d usuarios durante %d s contra %s%n", usuarios, segundos, base);
        for (int u = 0; u < usuarios; u++) {
            final String viaje = viajes.get(u)[0];
            final int capacidad = Integer.parseInt(viajes.get(u)[1]);
            hilos.submit(() -> {
                int asiento = 0;
                while (System.nanoTime() < fin) {
                    asiento = asiento % capacidad + 1;
                    String cuerpo = "{\"viajeId\":\"" + viaje + "\",\"asiento\":" + asiento + ",\"cliente\":\"Carga\"}";
                    var r = enviar(http, "POST", base + "/api/reservas", cuerpo, inicio, "retener", registros);
                    if (r == null || r.statusCode() != 201) continue;
                    Matcher id = ID.matcher(r.body());
                    if (!id.find()) continue;
                    // Liberar es idempotente: si falla por la caida, se reintenta una vez.
                    var c = enviar(http, "DELETE", base + "/api/reservas/" + id.group(1), null, inicio, "liberar", registros);
                    if (c == null || c.statusCode() >= 500) {
                        pausa(300);
                        enviar(http, "DELETE", base + "/api/reservas/" + id.group(1), null, inicio, "liberar-reintento", registros);
                    }
                }
                return null;
            });
        }
        hilos.shutdown();
        if (!hilos.awaitTermination(segundos + 60L, TimeUnit.SECONDS)) hilos.shutdownNow();
        resumir(new ArrayList<>(registros), segundos);
    }

    static HttpResponse<String> enviar(HttpClient http, String metodo, String url, String cuerpo, long inicio,
                                       String operacion, Queue<Registro> registros) {
        long t = System.nanoTime();
        try {
            var solicitud = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .method(metodo, cuerpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(cuerpo))
                .build();
            var r = http.send(solicitud, HttpResponse.BodyHandlers.ofString());
            registros.add(new Registro((t - inicio) / 1_000_000, operacion, r.statusCode(),
                r.headers().firstValue("X-Instancia").orElse("-"), (System.nanoTime() - t) / 1_000_000));
            return r;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            registros.add(new Registro((t - inicio) / 1_000_000, operacion, 0, "sin respuesta", (System.nanoTime() - t) / 1_000_000));
            return null;
        }
    }

    static void pausa(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    static void resumir(List<Registro> registros, int segundos) throws Exception {
        registros.sort(Comparator.comparingLong(Registro::ms));
        Map<Integer, Integer> porEstado = new TreeMap<>();
        Map<String, Integer> porInstancia = new TreeMap<>();
        // Linea de tiempo: por segundo, respuestas correctas de cada instancia y fallas.
        SortedMap<Long, Map<String, Integer>> porSegundo = new TreeMap<>();
        List<Registro> fallas = new ArrayList<>();
        for (Registro r : registros) {
            porEstado.merge(r.estado(), 1, Integer::sum);
            porInstancia.merge(r.instancia(), 1, Integer::sum);
            boolean falla = r.estado() == 0 || r.estado() >= 500;
            if (falla) fallas.add(r);
            porSegundo.computeIfAbsent(r.ms() / 1000, k -> new TreeMap<>())
                .merge(falla ? "FALLA(" + (r.estado() == 0 ? "sin respuesta" : r.estado()) + ")" : r.instancia(), 1, Integer::sum);
        }
        StringBuilder texto = new StringBuilder();
        texto.append(String.format(Locale.ROOT, "Fecha: %s%nSolicitudes: %d en %d s%n", Instant.now(), registros.size(), segundos));
        texto.append("Por estado HTTP (0 = sin respuesta): ").append(porEstado).append(System.lineSeparator());
        texto.append("Por instancia: ").append(porInstancia).append(System.lineSeparator());
        texto.append("Fallas (5xx o sin respuesta): ").append(fallas.size()).append(System.lineSeparator());
        for (Registro f : fallas) {
            texto.append(String.format(Locale.ROOT, "  t=%6d ms  %-18s estado=%d  %d ms%n",
                f.ms(), f.operacion(), f.estado(), f.latenciaMs()));
        }
        texto.append("Linea de tiempo (segundo: respuestas por instancia):").append(System.lineSeparator());
        porSegundo.forEach((s, mapa) -> texto.append(String.format("  %3d s  %s%n", s, mapa)));
        System.out.print(texto);

        Path carpeta = Path.of("evidencias");
        Files.createDirectories(carpeta);
        String sello = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now());
        Path resumen = carpeta.resolve("failover-" + sello + ".txt");
        Files.writeString(resumen, texto, StandardCharsets.UTF_8);
        StringBuilder csv = new StringBuilder("ms,operacion,estado,instancia,latencia_ms\n");
        for (Registro r : registros) {
            csv.append(r.ms()).append(',').append(r.operacion()).append(',').append(r.estado()).append(',')
               .append(r.instancia()).append(',').append(r.latenciaMs()).append('\n');
        }
        Files.writeString(carpeta.resolve("failover-" + sello + ".csv"), csv, StandardCharsets.UTF_8);
        System.out.println("Evidencia: " + resumen.toAbsolutePath());
    }
}
