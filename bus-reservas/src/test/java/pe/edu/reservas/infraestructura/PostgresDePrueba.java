package pe.edu.reservas.infraestructura;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Un solo PostgreSQL 16 en Docker para todas las pruebas *IT de esta JVM.
 * Mismo limite de memoria que en docker-compose.yml. Testcontainers lo elimina al terminar.
 */
final class PostgresDePrueba {
    private static final PostgreSQLContainer<?> CONTENEDOR =
        new PostgreSQLContainer<>(DockerImageName.parse("postgres:16"))
            .withDatabaseName("rutabus").withUsername("rutabus").withPassword("solo-para-pruebas")
            // fsync=off solo acelera las pruebas; nunca se usa en docker-compose.yml.
            .withCommand("postgres", "-c", "max_connections=50", "-c", "shared_buffers=128MB", "-c", "fsync=off")
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(512L * 1024 * 1024));

    static { CONTENEDOR.start(); }

    private PostgresDePrueba() {}

    /** Pool propio: dos pools distintos se comportan como dos instancias de la aplicacion. */
    static HikariDataSource nuevoPool(int conexiones) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(CONTENEDOR.getJdbcUrl());
        config.setUsername(CONTENEDOR.getUsername());
        config.setPassword(CONTENEDOR.getPassword());
        config.setMaximumPoolSize(conexiones);
        return new HikariDataSource(config);
    }

    /** Deja la base vacia, como un "docker compose down -v". */
    static void reiniciarEsquema() {
        try (HikariDataSource pool = nuevoPool(1)) {
            new JdbcTemplate(pool).execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public");
        }
    }

    /** Base vacia, migrada y con el catalogo cargado: lo mismo que hace la app al arrancar. */
    static InicializadorCatalogo.CatalogoCargado baseLista(DataSource pool) {
        reiniciarEsquema();
        Flyway.configure().dataSource(pool).locations("classpath:db/migration").load().migrate();
        return new InicializadorCatalogo(new JdbcTemplate(pool), new DataSourceTransactionManager(pool),
            Clock.system(InicializadorCatalogo.ZONA)).inicializar();
    }

    static String url() { return CONTENEDOR.getJdbcUrl(); }
    static String usuario() { return CONTENEDOR.getUsername(); }
    static String clave() { return CONTENEDOR.getPassword(); }
}
