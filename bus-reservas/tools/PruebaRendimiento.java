import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;

/**
 * Prueba de rendimiento de UNA corrida (la matriz completa la orquesta scripts/prueba-rendimiento.ps1).
 *
 *   java tools/PruebaRendimiento.java --url http://127.0.0.1:8080 --config 2-instancias
 *        --escenario A --usuarios 50 --repeticion 1 --rampa 5 --medicion 30 --salida carpeta
 *
 * Modelo cerrado: 1 hilo por usuario virtual; cada uno repite su ciclo sin pausa.
 * Solo se miden las solicitudes que EMPIEZAN dentro de la ventana [rampa, rampa + medicion).
 *
 * Escenario A (capacidad, sin contencion): GET asientos -> POST retener -> DELETE liberar.
 * Escenario B (semaforo de pagos):          POST retener -> POST confirmacion (pago simulado 400 ms).
 * Cada ciclo toma un asiento libre distinto de una cola comun, asi que los usuarios no compiten
 * por el mismo asiento (la contencion ya la mide la prueba 1/99). En A el asiento vuelve a la cola.
 *
 * Escribe crudo/<corrida>.csv (una fila por solicitud) y agrega filas a resumen.csv.
 */
public class PruebaRendimiento {
    record Solicitud(long inicioNs, String operacion, int estado, long latenciaNs, String instancia) {}
    record Asiento(String viaje, int numero) {}

    static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"([a-f0-9-]{36})\"");
    static final Pattern VIAJE = Pattern.compile("\"id\"\\s*:\\s*\"(LIM-[A-Z0-9-]+)\"[^}]*?\"capacidad\"\\s*:\\s*(\\d+)");
    static final String CABECERA_RESUMEN = "config,escenario,usuarios,repeticion,operacion,solicitudes,media_ms,"
        + "p50_ms,p95_ms,p99_ms,max_ms,throughput_rps,errores,tasa_error,conflictos_409,saturados_429,descartadas";

    public static void main(String[] args) throws Exception {
        Map<String, String> a = argumentos(args);
        String base = a.getOrDefault("url", "http://127.0.0.1:8080").replaceAll("/+$", "");
        String config = a.getOrDefault("config", "sin-nombre");
        String escenario = a.getOrDefault("escenario", "A").toUpperCase(Locale.ROOT);
        int usuarios = Integer.parseInt(a.getOrDefault("usuarios", "10"));
        int repeticion = Integer.parseInt(a.getOrDefault("repeticion", "1"));
        int rampa = Integer.parseInt(a.getOrDefault("rampa", "5"));
        int medicion = Integer.parseInt(a.getOrDefault("medicion", "30"));
        Path salida = Path.of(a.getOrDefault("salida", "rendimiento-local"));
        if (!escenario.matches("[AB]") || usuarios < 1 || usuarios > 300 || medicion < 1 || rampa < 0) {
            throw new IllegalArgumentException("Revisa --escenario (A o B), --usuarios (1-300), --rampa y --medicion.");
        }

        // Hilos daemon: al terminar la corrida, la JVM no debe quedar esperando a este pool.
        ExecutorService ioHttp = Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "http-io");
            t.setDaemon(true);
            return t;
        });
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1).executor(ioHttp).build();
        ConcurrentLinkedQueue<Asiento> libres = asientosLibres(http, base);

        List<Solicitud> registro = Collections.synchronizedList(new ArrayList<>(200_000));
        AtomicBoolean seguir = new AtomicBoolean(true);
        long inicio = System.nanoTime();
        long desde = inicio + Duration.ofSeconds(rampa).toNanos();
        long hasta = desde + Duration.ofSeconds(medicion).toNanos();
        CountDownLatch listos = new CountDownLatch(usuarios);
        List<Thread> hilos = new ArrayList<>();
        for (int u = 0; u < usuarios; u++) {
            Thread hilo = new Thread(() -> {
                listos.countDown();
                while (seguir.get()) {
                    Asiento asiento = libres.poll();
                    if (asiento == null) { System.err.println("Sin asientos libres."); return; }
                    ciclo(http, base, escenario, asiento, libres, registro);
                }
            }, "usuario-" + u);
            hilo.setDaemon(true);
            hilos.add(hilo);
            hilo.start();
        }
        listos.await();
        Thread.sleep(Math.max(0, (hasta - System.nanoTime()) / 1_000_000));
        seguir.set(false);
        for (Thread h : hilos) h.join(15_000); // Deja terminar las solicitudes en curso.

        List<Solicitud> todas;
        synchronized (registro) { todas = new ArrayList<>(registro); }
        List<Solicitud> medidas = todas.stream().filter(s -> s.inicioNs() >= desde && s.inicioNs() < hasta).toList();
        int descartadas = todas.size() - medidas.size();
        String corrida = String.format(Locale.ROOT, "%s-%s-u%03d-r%d", config, escenario, usuarios, repeticion);

        Path crudo = salida.resolve("crudo");
        Files.createDirectories(crudo);
        StringBuilder csv = new StringBuilder("inicio_ms,operacion,estado,latencia_ms,instancia,medida\n");
        for (Solicitud s : todas) {
            boolean medida = s.inicioNs() >= desde && s.inicioNs() < hasta;
            csv.append(String.format(Locale.ROOT, "%.3f,%s,%d,%.3f,%s,%d%n", (s.inicioNs() - inicio) / 1e6,
                s.operacion(), s.estado(), s.latenciaNs() / 1e6, s.instancia(), medida ? 1 : 0));
        }
        Files.writeString(crudo.resolve(corrida + ".csv"), csv, StandardCharsets.UTF_8);

        Path resumen = salida.resolve("resumen.csv");
        boolean nuevo = Files.notExists(resumen);
        StringBuilder filas = new StringBuilder(nuevo ? CABECERA_RESUMEN + "\n" : "");
        filas.append(fila(config, escenario, usuarios, repeticion, "TOTAL", medidas, medicion, descartadas));
        for (String op : new TreeSet<>(medidas.stream().map(Solicitud::operacion).toList())) {
            filas.append(fila(config, escenario, usuarios, repeticion, op,
                medidas.stream().filter(s -> s.operacion().equals(op)).toList(), medicion, descartadas));
        }
        Files.writeString(resumen, filas, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);

        Map<String, Long> porInstancia = new TreeMap<>();
        medidas.forEach(s -> porInstancia.merge(s.instancia(), 1L, Long::sum));
        System.out.print(filas.toString().replace(CABECERA_RESUMEN + "\n", ""));
        System.out.println("Por instancia: " + porInstancia + " | descartadas (rampa y cierre): " + descartadas);
        System.exit(0);
    }

    /** Un ciclo del escenario. Registra cada solicitud y devuelve el asiento a la cola cuando queda libre. */
    static void ciclo(HttpClient http, String base, String escenario, Asiento asiento,
                      Queue<Asiento> libres, List<Solicitud> registro) {
        if (escenario.equals("A")) {
            enviar(http, "GET", base + "/api/viajes/" + asiento.viaje() + "/asientos", null, "asientos", registro);
        }
        String cuerpo = "{\"viajeId\":\"" + asiento.viaje() + "\",\"asiento\":" + asiento.numero()
            + ",\"cliente\":\"Rendimiento\"}";
        HttpResponse<String> r = enviar(http, "POST", base + "/api/reservas", cuerpo, "retener", registro);
        if (r == null || r.statusCode() != 201) return; // Resultado incierto: ese asiento no se reutiliza.
        Matcher id = ID.matcher(r.body());
        if (!id.find()) return;
        if (escenario.equals("A")) {
            HttpResponse<String> c = enviar(http, "DELETE", base + "/api/reservas/" + id.group(1), null, "liberar", registro);
            if (c != null && c.statusCode() == 200) libres.add(asiento);
        } else {
            enviar(http, "POST", base + "/api/reservas/" + id.group(1) + "/confirmacion", null, "confirmar", registro);
        }
    }

    static HttpResponse<String> enviar(HttpClient http, String metodo, String url, String cuerpo,
                                       String operacion, List<Solicitud> registro) {
        long t = System.nanoTime();
        try {
            HttpRequest solicitud = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .method(metodo, cuerpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(cuerpo))
                .build();
            HttpResponse<String> r = http.send(solicitud, HttpResponse.BodyHandlers.ofString());
            registro.add(new Solicitud(t, operacion, r.statusCode(), System.nanoTime() - t,
                r.headers().firstValue("X-Instancia").orElse("-")));
            return r;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            registro.add(new Solicitud(t, operacion, 0, System.nanoTime() - t, "sin-respuesta"));
            return null;
        }
    }

    /** Todos los asientos de todos los viajes, menos LIM-ICA-01 (reservado para la prueba 1/99), en orden mezclado. */
    static ConcurrentLinkedQueue<Asiento> asientosLibres(HttpClient http, String base) throws Exception {
        String catalogo = http.send(HttpRequest.newBuilder(URI.create(base + "/api/viajes"))
            .timeout(Duration.ofSeconds(15)).build(), HttpResponse.BodyHandlers.ofString()).body();
        List<Asiento> lista = new ArrayList<>();
        Matcher m = VIAJE.matcher(catalogo);
        while (m.find()) {
            if (m.group(1).equals("LIM-ICA-01")) continue;
            for (int n = 1; n <= Integer.parseInt(m.group(2)); n++) lista.add(new Asiento(m.group(1), n));
        }
        if (lista.isEmpty()) throw new IllegalStateException("No se pudo leer el catalogo de " + base);
        Collections.shuffle(lista, new Random(42));
        return new ConcurrentLinkedQueue<>(lista);
    }

    static String fila(String config, String escenario, int usuarios, int repeticion, String operacion,
                       List<Solicitud> s, int medicion, int descartadas) {
        long[] lat = s.stream().mapToLong(Solicitud::latenciaNs).sorted().toArray();
        long errores = s.stream().filter(x -> x.estado() == 0 || x.estado() >= 500).count();
        long c409 = s.stream().filter(x -> x.estado() == 409).count();
        long c429 = s.stream().filter(x -> x.estado() == 429).count();
        double media = lat.length == 0 ? 0 : Arrays.stream(lat).average().orElse(0) / 1e6;
        return String.format(Locale.ROOT, "%s,%s,%d,%d,%s,%d,%.3f,%.3f,%.3f,%.3f,%.3f,%.2f,%d,%.5f,%d,%d,%d%n",
            config, escenario, usuarios, repeticion, operacion, lat.length, media,
            percentil(lat, 50), percentil(lat, 95), percentil(lat, 99), lat.length == 0 ? 0 : lat[lat.length - 1] / 1e6,
            lat.length / (double) medicion, errores, lat.length == 0 ? 0 : errores / (double) lat.length, c409, c429,
            descartadas);
    }

    /** Percentil por el metodo del rango mas cercano (nearest-rank). */
    static double percentil(long[] ordenadas, int p) {
        if (ordenadas.length == 0) return 0;
        int i = (int) Math.ceil(p / 100.0 * ordenadas.length) - 1;
        return ordenadas[Math.max(0, Math.min(i, ordenadas.length - 1))] / 1e6;
    }

    static Map<String, String> argumentos(String[] args) {
        Map<String, String> mapa = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            if (!args[i].startsWith("--")) throw new IllegalArgumentException("Argumento inesperado: " + args[i]);
            mapa.put(args[i].substring(2), args[i + 1]);
        }
        return mapa;
    }
}
