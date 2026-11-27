package pe.edu.reservas.infraestructura;

import static org.junit.jupiter.api.Assertions.*;

import com.zaxxer.hikari.HikariDataSource;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import pe.edu.reservas.infraestructura.InicializadorCatalogo.CatalogoCargado;

/** Etapa 2: esquema, carga inicial unica y defensa del indice unico, contra PostgreSQL real. */
class EsquemaPostgresIT {
    static final Clock HOY = Clock.fixed(Instant.parse("2026-11-27T15:00:00Z"), ZoneOffset.UTC);
    static final LocalDate FECHA_HOY = LocalDate.of(2026, 11, 27);

    @BeforeEach void baseVacia() { PostgresDePrueba.reiniciarEsquema(); }

    static void migrar(DataSource pool) {
        Flyway.configure().dataSource(pool).locations("classpath:db/migration").load().migrate();
    }

    static CatalogoCargado inicializar(DataSource pool, Clock reloj) {
        return new InicializadorCatalogo(new JdbcTemplate(pool), new DataSourceTransactionManager(pool), reloj)
            .inicializar();
    }

    static long contar(JdbcTemplate jdbc, String sql) { return jdbc.queryForObject(sql, Long.class); }

    @Test void laPrimeraCargaCrea504ViajesY18144Asientos() {
        try (HikariDataSource pool = PostgresDePrueba.nuevoPool(2)) {
            migrar(pool);
            CatalogoCargado catalogo = inicializar(pool, HOY);
            JdbcTemplate jdbc = new JdbcTemplate(pool);

            assertEquals(FECHA_HOY, catalogo.fechaBase());
            assertEquals(504, catalogo.viajes().size());
            assertEquals(504, contar(jdbc, "SELECT count(*) FROM viaje"));
            assertEquals(18_144, contar(jdbc, "SELECT count(*) FROM asiento"));
            assertEquals(1, contar(jdbc, "SELECT count(*) FROM catalogo"));
            // Cada viaje tiene exactamente los asientos 1..capacidad.
            assertEquals(0, contar(jdbc, """
                SELECT count(*) FROM viaje v
                WHERE (SELECT count(*) FROM asiento a WHERE a.viaje_id = v.id) <> v.capacidad
                   OR (SELECT max(numero) FROM asiento a WHERE a.viaje_id = v.id) <> v.capacidad"""));
            assertEquals(FECHA_HOY.plusDays(1), jdbc.queryForObject(
                "SELECT fecha FROM viaje WHERE id = 'LIM-ICA-01'", LocalDate.class));
        }
    }

    @Test void dosInstanciasArrancandoALaVezCarganElCatalogoUnaSolaVez() throws Exception {
        try (HikariDataSource poolA = PostgresDePrueba.nuevoPool(2);
             HikariDataSource poolB = PostgresDePrueba.nuevoPool(2)) {
            migrar(poolA);
            ExecutorService hilos = Executors.newFixedThreadPool(2);
            CyclicBarrier salida = new CyclicBarrier(2);
            try {
                Future<CatalogoCargado> a = hilos.submit(() -> { salida.await(5, TimeUnit.SECONDS); return inicializar(poolA, HOY); });
                Future<CatalogoCargado> b = hilos.submit(() -> { salida.await(5, TimeUnit.SECONDS); return inicializar(poolB, HOY); });
                CatalogoCargado ca = a.get(30, TimeUnit.SECONDS), cb = b.get(30, TimeUnit.SECONDS);
                assertEquals(ca.fechaBase(), cb.fechaBase());
                assertEquals(ca.viajes(), cb.viajes());
            } finally { hilos.shutdownNow(); }
            JdbcTemplate jdbc = new JdbcTemplate(poolA);
            assertEquals(1, contar(jdbc, "SELECT count(*) FROM catalogo"));
            assertEquals(504, contar(jdbc, "SELECT count(*) FROM viaje"));
            assertEquals(18_144, contar(jdbc, "SELECT count(*) FROM asiento"));
        }
    }

    @Test void dosMigracionesALaVezAplicanV1UnaSolaVez() throws Exception {
        try (HikariDataSource poolA = PostgresDePrueba.nuevoPool(2);
             HikariDataSource poolB = PostgresDePrueba.nuevoPool(2)) {
            ExecutorService hilos = Executors.newFixedThreadPool(2);
            CyclicBarrier salida = new CyclicBarrier(2);
            try {
                Future<?> a = hilos.submit(() -> { salida.await(5, TimeUnit.SECONDS); migrar(poolA); return null; });
                Future<?> b = hilos.submit(() -> { salida.await(5, TimeUnit.SECONDS); migrar(poolB); return null; });
                a.get(30, TimeUnit.SECONDS);
                b.get(30, TimeUnit.SECONDS);
            } finally { hilos.shutdownNow(); }
            assertEquals(1, contar(new JdbcTemplate(poolA),
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success"));
        }
    }

    @Test void reiniciarOtroDiaConservaLaFechaDeLaPrimeraCarga() {
        try (HikariDataSource pool = PostgresDePrueba.nuevoPool(2)) {
            migrar(pool);
            CatalogoCargado primera = inicializar(pool, HOY);
            CatalogoCargado tresDiasDespues = inicializar(pool, Clock.offset(HOY, Duration.ofDays(3)));
            assertEquals(primera.fechaBase(), tresDiasDespues.fechaBase());
            assertEquals(primera.viajes(), tresDiasDespues.viajes());
        }
    }

    @Test void siElCatalogoGuardadoNoCoincideLaAplicacionNoArranca() {
        try (HikariDataSource pool = PostgresDePrueba.nuevoPool(2)) {
            migrar(pool);
            inicializar(pool, HOY);
            new JdbcTemplate(pool).update("UPDATE viaje SET capacidad = 99 WHERE id = 'LIM-ICA-01'");
            var error = assertThrows(IllegalStateException.class, () -> inicializar(pool, HOY));
            assertTrue(error.getMessage().contains("docker compose down -v"));
        }
    }

    @Test void elIndiceUnicoRechazaDosReservasActivasParaElMismoAsiento() {
        try (HikariDataSource pool = PostgresDePrueba.nuevoPool(2)) {
            migrar(pool);
            inicializar(pool, HOY);
            JdbcTemplate jdbc = new JdbcTemplate(pool);
            UUID primera = UUID.randomUUID();
            insertarReserva(jdbc, primera, "RETENIDA");

            // Segunda retencion o venta del mismo asiento: la base la rechaza aunque Java no la impidiera.
            assertThrows(DuplicateKeyException.class, () -> insertarReserva(jdbc, UUID.randomUUID(), "RETENIDA"));
            jdbc.update("UPDATE reserva SET estado = 'CONFIRMADA' WHERE id = ?", primera);
            assertThrows(DuplicateKeyException.class, () -> insertarReserva(jdbc, UUID.randomUUID(), "RETENIDA"));

            // Las reservas cerradas no ocupan el asiento: se permite un historial.
            jdbc.update("UPDATE reserva SET estado = 'CANCELADA' WHERE id = ?", primera);
            insertarReserva(jdbc, UUID.randomUUID(), "EXPIRADA");
            insertarReserva(jdbc, UUID.randomUUID(), "RETENIDA");
            assertEquals(1, contar(jdbc, """
                SELECT count(*) FROM reserva
                WHERE viaje_id = 'LIM-ICA-01' AND asiento = 20 AND estado IN ('RETENIDA', 'CONFIRMADA')"""));
        }
    }

    static void insertarReserva(JdbcTemplate jdbc, UUID id, String estado) {
        jdbc.update("""
            INSERT INTO reserva (id, viaje_id, asiento, cliente, estado, creada_en, vence_en, actualizada_en)
            VALUES (?, 'LIM-ICA-01', 20, 'Ana', ?, clock_timestamp(),
                    clock_timestamp() + interval '2 minutes', clock_timestamp())""", id, estado);
    }
}
