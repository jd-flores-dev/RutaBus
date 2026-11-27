package pe.edu.reservas.infraestructura;

import static org.junit.jupiter.api.Assertions.*;

import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import pe.edu.reservas.aplicacion.ServicioOpiniones;
import pe.edu.reservas.dominio.ErrorReserva;
import pe.edu.reservas.dominio.Modelo.Valoraciones;

/** Etapa 4: opiniones en PostgreSQL, compartidas por dos "instancias" con pools distintos. */
class OpinionesPostgresIT {
    HikariDataSource poolA, poolB;
    ServicioOpiniones instanciaA, instanciaB;

    @BeforeEach void dosInstancias() {
        poolA = PostgresDePrueba.nuevoPool(10);
        poolB = PostgresDePrueba.nuevoPool(10);
        PostgresDePrueba.baseLista(poolA);
        instanciaA = new ServicioOpiniones(Clock.systemUTC(),
            new OpinionesPostgres(new JdbcTemplate(poolA), new DataSourceTransactionManager(poolA)));
        instanciaB = new ServicioOpiniones(Clock.systemUTC(),
            new OpinionesPostgres(new JdbcTemplate(poolB), new DataSourceTransactionManager(poolB)));
    }

    @AfterEach void cerrar() { poolA.close(); poolB.close(); }

    @Test void cienOpinionesConcurrentesDesdeDosInstanciasConservanLos100Votos() throws Exception {
        ExecutorService hilos = Executors.newFixedThreadPool(24);
        CountDownLatch inicio = new CountDownLatch(1);
        try {
            List<Future<?>> tareas = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                final int n = i;
                tareas.add(hilos.submit(() -> {
                    inicio.await(5, TimeUnit.SECONDS);
                    (n % 2 == 0 ? instanciaA : instanciaB).guardar("costa", UUID.randomUUID(), "Viajero " + n, n % 5 + 1, "");
                    return null;
                }));
            }
            inicio.countDown();
            for (var tarea : tareas) tarea.get(30, TimeUnit.SECONDS);
        } finally { hilos.shutdownNow(); }
        for (ServicioOpiniones instancia : List.of(instanciaA, instanciaB)) {
            Valoraciones resumen = instancia.consultar("costa");
            assertEquals(100, resumen.total());
            assertEquals(3.0, resumen.promedio());
            for (int estrellas = 1; estrellas <= 5; estrellas++) assertEquals(20, resumen.distribucion().get(estrellas));
            assertEquals(20, resumen.opiniones().size()); // Solo las 20 mas recientes.
        }
    }

    @Test void editarDesdeLaOtraInstanciaNoDuplicaElVotoYConservaElId() {
        assertEquals(0, instanciaA.consultar("brisa").total());
        UUID navegador = UUID.randomUUID();
        Valoraciones creada = instanciaA.guardar("brisa", navegador, "Ana", 5, "Muy cómodo");
        Valoraciones editada = instanciaB.guardar("brisa", navegador, "Ana", 4, "Opinión actualizada");
        assertEquals(1, editada.total());
        assertEquals(4.0, editada.promedio());
        assertEquals(1, editada.distribucion().get(4));
        assertEquals(creada.opiniones().get(0).id(), editada.opiniones().get(0).id());
        assertEquals("Opinión actualizada", instanciaA.consultar("brisa").opiniones().get(0).comentario());
        assertEquals(0, instanciaB.consultar("altura").total());
    }

    @Test void elMismoNavegadorGuardandoALaVezEnAmbasInstanciasDejaUnaSolaOpinion() throws Exception {
        UUID navegador = UUID.randomUUID();
        ExecutorService hilos = Executors.newFixedThreadPool(20);
        CountDownLatch inicio = new CountDownLatch(1);
        try {
            List<Future<?>> tareas = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                final int n = i;
                tareas.add(hilos.submit(() -> {
                    inicio.await(5, TimeUnit.SECONDS);
                    (n % 2 == 0 ? instanciaA : instanciaB).guardar("altura", navegador, "Luis", n % 5 + 1, "intento " + n);
                    return null;
                }));
            }
            inicio.countDown();
            for (var tarea : tareas) tarea.get(30, TimeUnit.SECONDS);
        } finally { hilos.shutdownNow(); }
        assertEquals(1, instanciaA.consultar("altura").total());
        assertEquals(1, new JdbcTemplate(poolA).queryForObject(
            "SELECT count(*) FROM opinion WHERE empresa_id = 'altura' AND cliente_id = ?", Integer.class, navegador));
    }

    @Test void elServicioValidaYLaBaseDefiendeLasMismasReglas() {
        assertThrows(ErrorReserva.class, () -> instanciaA.guardar("brisa", UUID.randomUUID(), "Ana", 6, ""));
        assertThrows(ErrorReserva.class, () -> instanciaA.consultar("no-existe"));
        // Aunque alguien saltara la validacion de Java, la base rechaza datos invalidos.
        assertThrows(DataIntegrityViolationException.class, () -> new JdbcTemplate(poolA).update("""
            INSERT INTO opinion (id, empresa_id, cliente_id, autor, estrellas, comentario, fecha)
            VALUES (gen_random_uuid(), 'brisa', gen_random_uuid(), 'Ana', 6, '', clock_timestamp())"""));
    }
}
