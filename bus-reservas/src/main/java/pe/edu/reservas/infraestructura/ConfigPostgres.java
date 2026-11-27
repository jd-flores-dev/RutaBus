package pe.edu.reservas.infraestructura;

import java.time.Clock;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Beans del perfil "postgres". Flyway ya aplico db/migration antes de crearlos. */
@Configuration
@Profile("postgres")
class ConfigPostgres {
    @Bean InicializadorCatalogo inicializadorCatalogo(JdbcTemplate jdbc, PlatformTransactionManager transacciones) {
        return new InicializadorCatalogo(jdbc, transacciones, Clock.system(InicializadorCatalogo.ZONA));
    }

    @Bean @DependsOnDatabaseInitialization
    InicializadorCatalogo.CatalogoCargado catalogoCargado(InicializadorCatalogo inicializador) {
        return inicializador.inicializar();
    }
}
