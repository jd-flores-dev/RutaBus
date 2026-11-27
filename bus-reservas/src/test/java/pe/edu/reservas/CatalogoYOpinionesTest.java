package pe.edu.reservas;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import pe.edu.reservas.aplicacion.ServicioOpiniones;
import pe.edu.reservas.dominio.ErrorReserva;
import pe.edu.reservas.infraestructura.*;
import static org.junit.jupiter.api.Assertions.*;

class CatalogoYOpinionesTest {
    final Clock reloj = Clock.fixed(Instant.parse("2026-10-16T20:00:00Z"), ZoneOffset.UTC);

    @Test void elCatalogoTieneDestinosEmpresasServiciosYFechasSinIdsDuplicados() {
        var viajes = CatalogoViajes.crear(reloj);
        assertEquals(8 * 3 * 3 * 7, viajes.size());
        assertEquals(viajes.size(), viajes.stream().map(v -> v.id()).distinct().count());
        assertEquals(8, viajes.stream().map(v -> v.destino()).distinct().count());
        assertEquals(3, viajes.stream().map(v -> v.empresaId()).distinct().count());
        assertEquals(Set.of(24, 36, 48), new HashSet<>(viajes.stream().map(v -> v.capacidad()).toList()));
        assertEquals(7, viajes.stream().map(v -> v.fecha()).distinct().count());
        assertTrue(viajes.stream().allMatch(v -> v.precio().signum() > 0 && !v.comodidades().isEmpty()));
    }

    @Test void llegadaYRecorridoCorrespondenAlViaje() {
        var viajes = CatalogoViajes.crear(reloj);
        for (var viaje : viajes) {
            assertEquals(LocalDateTime.of(viaje.fecha(), viaje.salida()).plusMinutes(viaje.duracionMinutos()), viaje.llegada());
            assertEquals(viaje.origen(), viaje.recorrido().get(0).nombre());
            assertEquals(viaje.destino(), viaje.recorrido().get(viaje.recorrido().size()-1).nombre());
        }
        var cajamarca = viajes.stream().filter(v -> v.id().equals("LIM-CAJ-01")).findFirst().orElseThrow();
        assertEquals(cajamarca.fecha().plusDays(1), cajamarca.llegada().toLocalDate());
        assertEquals(LocalTime.of(10,15), cajamarca.llegada().toLocalTime());
        var iqa = viajes.stream().filter(v -> v.id().equals("LIM-ICA-01")).findFirst().orElseThrow();
        assertNotEquals(cajamarca.recorrido(), iqa.recorrido());
    }

    @Test void elInventarioRespetaLaCapacidadDeCadaServicio() {
        var inventario = new InventarioEnMemoria(reloj, Duration.ofMinutes(2));
        for (int capacidad : List.of(24,36,48)) {
            var viaje = inventario.viajes().stream().filter(v -> v.capacidad()==capacidad).findFirst().orElseThrow();
            assertEquals(capacidad, inventario.asientos(viaje.id()).size());
            assertEquals(capacidad, inventario.retener(viaje.id(), capacidad, "Ana").asiento());
            assertThrows(ErrorReserva.class, () -> inventario.retener(viaje.id(), capacidad + 1, "Luis"));
        }
    }

    @Test void lasOpinionesEmpiezanVaciasYUnaEdicionNoDuplicaElVoto() {
        var servicio = new ServicioOpiniones(reloj);
        assertEquals(0, servicio.consultar("brisa").total());
        UUID navegador = UUID.randomUUID();
        servicio.guardar("brisa", navegador, "Ana", 5, "Muy cómodo");
        var editada = servicio.guardar("brisa", navegador, "Ana", 4, "Opinión actualizada");
        assertEquals(1, editada.total());
        assertEquals(4.0, editada.promedio());
        assertEquals(1, editada.distribucion().get(4));
        assertEquals(0, servicio.consultar("altura").total());
    }

    @Test void opinionesConcurrentesNoPierdenVotos() throws Exception {
        var servicio = new ServicioOpiniones(reloj);
        ExecutorService pool = Executors.newFixedThreadPool(12);
        CountDownLatch inicio = new CountDownLatch(1);
        try {
            List<Future<?>> tareas = new ArrayList<>();
            for (int i=0;i<100;i++) {
                final int n=i;
                tareas.add(pool.submit(() -> {
                    if (!inicio.await(5,TimeUnit.SECONDS)) throw new AssertionError();
                    servicio.guardar("costa", UUID.randomUUID(), "Viajero " + n, n%5+1, "");
                    return null;
                }));
            }
            inicio.countDown();
            for (var tarea:tareas) tarea.get(10,TimeUnit.SECONDS);
            var resumen=servicio.consultar("costa");
            assertEquals(100,resumen.total());
            assertEquals(3.0,resumen.promedio());
            for(int estrellas=1;estrellas<=5;estrellas++)assertEquals(20,resumen.distribucion().get(estrellas));
        } finally { pool.shutdownNow(); }
    }

    @Test void seRechazanCalificacionesInvalidas() {
        var servicio = new ServicioOpiniones(reloj);
        assertThrows(ErrorReserva.class,()->servicio.guardar("brisa",UUID.randomUUID(),"Ana",0,""));
        assertThrows(ErrorReserva.class,()->servicio.guardar("brisa",UUID.randomUUID(),"Ana",6,""));
        assertThrows(ErrorReserva.class,()->servicio.guardar("brisa",null,"Ana",4,""));
        assertThrows(ErrorReserva.class,()->servicio.guardar("brisa",UUID.randomUUID()," ",4,""));
        assertThrows(ErrorReserva.class,()->servicio.guardar("brisa",UUID.randomUUID(),"Ana",4,"x".repeat(401)));
        assertThrows(ErrorReserva.class,()->servicio.consultar("no-existe"));
    }
}
