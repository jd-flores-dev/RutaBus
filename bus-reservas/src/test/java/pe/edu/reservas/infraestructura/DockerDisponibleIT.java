package pe.edu.reservas.infraestructura;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** Primera comprobacion: Testcontainers habla con Docker y PostgreSQL 16 responde. */
class DockerDisponibleIT {
    @Test void postgres16RespondeDentroDeDocker() {
        try (var pool = PostgresDePrueba.nuevoPool(1)) {
            JdbcTemplate jdbc = new JdbcTemplate(pool);
            int version = jdbc.queryForObject("SELECT current_setting('server_version_num')::int", Integer.class);
            assertTrue(version >= 160000 && version < 170000, "Se esperaba PostgreSQL 16 y llego " + version);
            assertEquals("128MB", jdbc.queryForObject("SHOW shared_buffers", String.class));
            assertEquals("50", jdbc.queryForObject("SHOW max_connections", String.class));
        }
    }
}
