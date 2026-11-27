package pe.edu.reservas.infraestructura;

import java.math.*;
import java.time.*;
import java.util.*;
import pe.edu.reservas.dominio.Modelo.*;

/** Empresas, tarifas, tiempos y servicios ficticios para el catalogo del proyecto. */
public final class CatalogoViajes {
    private CatalogoViajes() {}

    public static final List<Empresa> EMPRESAS = List.of(
        new Empresa("brisa", "BrisaRuta", "#1b596d", "BR"),
        new Empresa("altura", "AlturaBus", "#8b5a93", "AB"),
        new Empresa("costa", "CostaNexo", "#b77937", "CN"));

    private record Destino(String codigo, String nombre, int minutos, int precio, String[] paradas) {}
    private record Servicio(String nombre, int capacidad, int columnas, BigDecimal factor, List<String> comodidades) {}

    private static final List<Destino> DESTINOS = List.of(
        new Destino("ICA", "Ica", 300, 45, new String[]{"Lima", "Mala", "Cañete", "Chincha", "Ica"}),
        new Destino("ARE", "Arequipa", 960, 100, new String[]{"Lima", "Ica", "Nazca", "Camaná", "Arequipa"}),
        new Destino("CUS", "Cusco", 1260, 130, new String[]{"Lima", "Ica", "Nazca", "Abancay", "Cusco"}),
        new Destino("TRU", "Trujillo", 540, 65, new String[]{"Lima", "Huacho", "Barranca", "Chimbote", "Trujillo"}),
        new Destino("CHI", "Chiclayo", 780, 85, new String[]{"Lima", "Barranca", "Trujillo", "Pacasmayo", "Chiclayo"}),
        new Destino("PIU", "Piura", 960, 100, new String[]{"Lima", "Chimbote", "Trujillo", "Chiclayo", "Piura"}),
        new Destino("HUA", "Huaraz", 480, 60, new String[]{"Lima", "Huacho", "Barranca", "Huaraz"}),
        new Destino("CAJ", "Cajamarca", 900, 110, new String[]{"Lima", "Chimbote", "Trujillo", "Ciudad de Dios", "Cajamarca"}));

    private static final List<Servicio> SERVICIOS = List.of(
        new Servicio("Semi cama", 48, 4, BigDecimal.ONE,
            List.of("Asientos 140°", "Aire acondicionado", "Puerto USB", "Luz de lectura")),
        new Servicio("Cama", 36, 3, new BigDecimal("1.35"),
            List.of("Asientos 160°", "Aire acondicionado", "Puerto USB", "Wi-Fi", "Baño", "Manta")),
        new Servicio("Suite", 24, 3, new BigDecimal("1.70"),
            List.of("Asientos 180°", "Más espacio", "Puerto USB", "Wi-Fi", "Baño", "Manta", "Snack", "Atención a bordo")));

    public static List<Viaje> crear(Clock reloj) {
        List<Viaje> viajes = new ArrayList<>();
        LocalDate primera = LocalDate.now(reloj).plusDays(1);
        for (int dia = 0; dia < 7; dia++) {
            for (int d = 0; d < DESTINOS.size(); d++) {
                Destino destino = DESTINOS.get(d);
                for (int e = 0; e < EMPRESAS.size(); e++) {
                    Empresa empresa = EMPRESAS.get(e);
                    for (int s = 0; s < SERVICIOS.size(); s++) {
                        Servicio servicio = SERVICIOS.get(s);
                        String id = "LIM-" + destino.codigo() + "-" + (e + 1) + "-" + (s + 1) + "-D" + dia;
                        // Conserva los IDs de la primera entrega y del cliente de carga.
                        if (dia == 0 && e == 0 && s == 0 && (destino.codigo().equals("ICA") || destino.codigo().equals("CAJ"))) {
                            id = "LIM-" + destino.codigo() + "-01";
                        }
                        LocalDate fecha = primera.plusDays(dia);
                        LocalTime salida = LocalTime.of(s == 0 ? 9 : s == 1 ? 15 : 21, e * 20);
                        if (destino.codigo().equals("CAJ") && e == 0 && s == 0) salida = LocalTime.of(19, 15);
                        int duracion = destino.minutos() + e * 15;
                        BigDecimal precio = BigDecimal.valueOf(destino.precio() + e * 8L)
                            .multiply(servicio.factor()).setScale(2, RoundingMode.HALF_UP);
                        List<Parada> recorrido = new ArrayList<>();
                        int n = destino.paradas().length;
                        for (int p = 0; p < n; p++) {
                            double fraccion = p / (double)(n - 1);
                            int x = 44 + (int)(512 * fraccion);
                            int y = 125 + (int)(Math.sin(fraccion * Math.PI * (1 + (d % 3) * .32) + d * .75) * 46)
                                + (int)((d % 2 == 0 ? 22 : -22) * fraccion);
                            recorrido.add(new Parada(destino.paradas()[p], x, y));
                        }
                        viajes.add(new Viaje(id, "Lima", destino.nombre(), fecha, salida, precio,
                            servicio.capacidad(), empresa.id(), empresa.nombre(), servicio.nombre(),
                            servicio.columnas(), duracion, LocalDateTime.of(fecha, salida).plusMinutes(duracion),
                            servicio.comodidades(), List.copyOf(recorrido)));
                    }
                }
            }
        }
        return List.copyOf(viajes);
    }
}
