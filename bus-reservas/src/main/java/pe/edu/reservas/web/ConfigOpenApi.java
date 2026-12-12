package pe.edu.reservas.web;

import io.swagger.v3.oas.models.ExternalDocumentation;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pe.edu.reservas.ReservasApplication;

/**
 * Descripcion OpenAPI de la API REST (springdoc): /v3/api-docs en JSON y /swagger-ui.html para
 * probarla desde el navegador. Por Nginx (puerto 8080) cada pedido puede caer en otra instancia.
 */
@Configuration
public class ConfigOpenApi {
    @Bean
    public OpenAPI documentacionRutaBus() {
        return new OpenAPI()
            .info(new Info()
                .title("RutaBus · API REST de reservas")
                .version(ReservasApplication.VERSION)
                .description("""
                    Reservas de pasajes con concurrencia controlada: retener un asiento (con vencimiento), \
                    confirmar con pago simulado o liberar. La misma lógica atiende al portal web, a esta API \
                    y a los sockets TCP del cliente de escritorio.

                    Los avisos en vivo (ASIENTO_CAMBIO) no van por REST: viajan por el puerto 5000 con un \
                    protocolo de una línea JSON por mensaje, descrito en docs/PROTOCOLO-SOCKETS.md.

                    Errores: {"codigo": ..., "mensaje": ...} con 400 INVALIDO, 404 NO_ENCONTRADO, \
                    409 CONFLICTO, 429 SATURADO y 503 BD_NO_DISPONIBLE.""")
                .license(new License().name("MIT")))
            .externalDocs(new ExternalDocumentation()
                .description("Protocolo de sockets TCP (puerto 5000)")
                .url("https://github.com/jd-flores-dev/RutaBus/blob/main/docs/PROTOCOLO-SOCKETS.md"));
    }
}
