package pe.edu.reservas.infraestructura;

import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import pe.edu.reservas.aplicacion.AlmacenOpiniones;
import pe.edu.reservas.dominio.InventarioReservas;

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

    @Bean @ConditionalOnProperty(name = Configuracion.ALMACEN, havingValue = "postgres")
    InventarioReservas inventarioPostgres(JdbcTemplate jdbc, PlatformTransactionManager transacciones,
            InicializadorCatalogo.CatalogoCargado catalogo,
            @Value("${reservas.retencion-segundos}") long segundos) {
        return new InventarioPostgres(jdbc, transacciones, catalogo.viajes(), Duration.ofSeconds(segundos));
    }

    @Bean @ConditionalOnProperty(name = Configuracion.ALMACEN, havingValue = "postgres")
    AlmacenOpiniones opinionesPostgres(JdbcTemplate jdbc, PlatformTransactionManager transacciones) {
        return new OpinionesPostgres(jdbc, transacciones);
    }
}
