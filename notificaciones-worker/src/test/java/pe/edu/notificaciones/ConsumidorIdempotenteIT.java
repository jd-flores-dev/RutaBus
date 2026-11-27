package pe.edu.notificaciones;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

/** Etapa 9: el worker real contra PostgreSQL y RabbitMQ reales. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ConsumidorIdempotenteIT {
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16"))
        .withDatabaseName("notificaciones").withUsername("notificaciones").withPassword("solo-para-pruebas")
        .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(512L * 1024 * 1024));
    static final RabbitMQContainer RABBIT = new RabbitMQContainer(DockerImageName.parse("rabbitmq:3-management"))
        .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(400L * 1024 * 1024));

    static {
        POSTGRES.start();
        RABBIT.start();
    }

    @DynamicPropertySource static void conexiones(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        p.add("spring.datasource.username", POSTGRES::getUsername);
        p.add("spring.datasource.password", POSTGRES::getPassword);
        p.add("spring.rabbitmq.host", RABBIT::getHost);
        p.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        p.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        p.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
    }

    @Autowired RabbitTemplate rabbit;
    @Autowired RabbitAdmin admin;
    @Autowired JdbcTemplate jdbc;
    @Autowired RabbitListenerEndpointRegistry consumidores;

    @BeforeEach void limpiar() {
        consumidores.getListenerContainer("notificaciones").start();
        admin.purgeQueue(ConfigRabbit.COLA_NOTIFICACIONES, false);
        admin.purgeQueue(ConfigRabbit.COLA_ERRORES, false);
        jdbc.execute("TRUNCATE notificacion, evento_procesado");
    }

    static String evento(UUID eventoId, String cliente) {
        return """
            {"version":1,"eventoId":"%s","tipo":"ReservaConfirmada","reservaId":"%s","cliente":"%s",
             "viajeId":"LIM-ICA-01","asiento":20,"destino":"Ica","empresaId":"brisa","fecha":"2026-11-28",
             "salida":"09:00","precio":45.00,"confirmadaEn":"2026-11-27T15:00:00.000000Z","campoNuevo":"se ignora"}
            """.formatted(eventoId, UUID.randomUUID(), cliente);
    }

    void publicar(String cuerpo, String messageId) {
        MessageProperties propiedades = new MessageProperties();
        propiedades.setMessageId(messageId);
        propiedades.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        propiedades.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        rabbit.send(ConfigRabbit.EXCHANGE, ConfigRabbit.RUTA_CONFIRMADA,
            new Message(cuerpo.getBytes(StandardCharsets.UTF_8), propiedades));
    }

    int notificaciones(UUID eventoId) {
        return jdbc.queryForObject("SELECT count(*) FROM notificacion WHERE evento_id = ?", Integer.class, eventoId);
    }

    int entregas(UUID eventoId) {
        Integer n = jdbc.query("SELECT entregas FROM evento_procesado WHERE evento_id = ?",
            rs -> rs.next() ? rs.getInt(1) : 0, eventoId);
        return n == null ? 0 : n;
    }

    @Test void elMismoMensajeEntregadoDosVecesProduceUnaSolaNotificacion() {
        UUID id = UUID.randomUUID();
        String cuerpo = evento(id, "Ana");
        publicar(cuerpo, id.toString());
        publicar(cuerpo, id.toString());
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertEquals(2, entregas(id)));
        assertEquals(1, notificaciones(id));
        String texto = jdbc.queryForObject("SELECT mensaje FROM notificacion WHERE evento_id = ?", String.class, id);
        assertTrue(texto.contains("Ana") && texto.contains("Ica") && texto.contains("asiento 20"), texto);
    }

    @Test void diezEntregasSimultaneasDelMismoEventoProducenUnaSolaNotificacion() {
        UUID id = UUID.randomUUID();
        String cuerpo = evento(id, "Luis");
        for (int i = 0; i < 10; i++) publicar(cuerpo, id.toString());
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertEquals(10, entregas(id)));
        assertEquals(1, notificaciones(id));
    }

    @Test void unMensajeInvalidoVaALaDlqSinReintentosYElWorkerSigue() {
        long inicio = System.nanoTime();
        publicar("esto no es JSON", UUID.randomUUID().toString());
        UUID otro = UUID.randomUUID();
        publicar(evento(otro, "Eva"), UUID.randomUUID().toString()); // messageId distinto del eventoId

        Message primero = rabbit.receive(ConfigRabbit.COLA_ERRORES, 10_000);
        Message segundo = rabbit.receive(ConfigRabbit.COLA_ERRORES, 10_000);
        assertNotNull(primero, "El mensaje invalido debe terminar en la DLQ");
        assertNotNull(segundo, "El mensaje con id inconsistente debe terminar en la DLQ");
        assertTrue(Duration.ofNanos(System.nanoTime() - inicio).toSeconds() < 8,
            "Sin reintentos: con ellos tardaria al menos 15 s");
        assertEquals(0, notificaciones(otro));

        // El worker no se detuvo: un mensaje valido posterior se procesa normalmente.
        UUID valido = UUID.randomUUID();
        publicar(evento(valido, "Rosa"), valido.toString());
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertEquals(1, notificaciones(valido)));
    }

    @Test void conElConsumidorDetenidoLosMensajesEsperanYSeProcesanAlVolver() {
        consumidores.getListenerContainer("notificaciones").stop();
        UUID[] ids = new UUID[5];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = UUID.randomUUID();
            publicar(evento(ids[i], "Cliente " + i), ids[i].toString());
        }
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
            assertEquals(5, admin.getQueueInfo(ConfigRabbit.COLA_NOTIFICACIONES).getMessageCount()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM notificacion", Integer.class));

        consumidores.getListenerContainer("notificaciones").start();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
            assertEquals(5, jdbc.queryForObject("SELECT count(*) FROM notificacion", Integer.class)));
        for (UUID id : ids) assertEquals(1, notificaciones(id));
    }
}
