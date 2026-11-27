package pe.edu.reservas.infraestructura;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;
import pe.edu.reservas.dominio.Modelo.*;

/** Etapa 8: el publicador envia el outbox a RabbitMQ real, una vez por evento y sin perder ninguno. */
class PublicadorOutboxIT {
    static final RabbitMQContainer RABBIT = new RabbitMQContainer(DockerImageName.parse("rabbitmq:3-management"))
        .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(400L * 1024 * 1024));

    static { RABBIT.start(); }

    HikariDataSource pool;
    InventarioPostgres inventario;
    JdbcTemplate jdbc;
    List<CachingConnectionFactory> conexiones = new ArrayList<>();
    RabbitAdmin admin;
    RabbitTemplate lector;

    @BeforeEach void preparar() {
        pool = PostgresDePrueba.nuevoPool(10);
        List<Viaje> viajes = PostgresDePrueba.baseLista(pool).viajes();
        inventario = new InventarioPostgres(new JdbcTemplate(pool), new DataSourceTransactionManager(pool),
            viajes, Duration.ofMinutes(2));
        jdbc = new JdbcTemplate(pool);
        CachingConnectionFactory conexion = conexion(RABBIT.getAmqpPort());
        admin = new RabbitAdmin(conexion);
        admin.deleteQueue(ConfigRabbit.COLA_NOTIFICACIONES);
        admin.deleteQueue(ConfigRabbit.COLA_ERRORES);
        declararTopologia();
        lector = new RabbitTemplate(conexion);
    }

    @AfterEach void cerrar() {
        conexiones.forEach(CachingConnectionFactory::destroy);
        pool.close();
    }

    CachingConnectionFactory conexion(int puerto) {
        CachingConnectionFactory c = new CachingConnectionFactory(RABBIT.getHost(), puerto);
        c.setUsername(RABBIT.getAdminUsername());
        c.setPassword(RABBIT.getAdminPassword());
        c.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        c.setPublisherReturns(true);
        c.setConnectionTimeout(2000);
        conexiones.add(c);
        return c;
    }

    /** Igual que la aplicacion: RabbitTemplate con mensajes obligatorios. */
    PublicadorOutbox publicador(HikariDataSource base, CachingConnectionFactory conexion) {
        RabbitTemplate rabbit = new RabbitTemplate(conexion);
        rabbit.setMandatory(true);
        return new PublicadorOutbox(new JdbcTemplate(base), new DataSourceTransactionManager(base), rabbit, "prueba");
    }

    void declararTopologia() {
        for (Declarable d : ConfigRabbit.topologia().getDeclarables()) {
            if (d instanceof Exchange e) admin.declareExchange(e);
            else if (d instanceof org.springframework.amqp.core.Queue q) admin.declareQueue(q);
            else if (d instanceof Binding b) admin.declareBinding(b);
        }
    }

    int vendidas = 0; // Cada venta usa un asiento nuevo, aunque se llame varias veces a vender().

    /** Crea n ventas confirmadas (cada una deja un evento pendiente en el outbox). */
    List<UUID> vender(int n) {
        List<UUID> reservas = new ArrayList<>();
        List<String> viajes = inventario.viajes().stream().filter(v -> v.capacidad() == 48).map(Viaje::id).toList();
        for (int k = 0; k < n; k++) {
            int i = vendidas++;
            Reserva r = inventario.retener(viajes.get(i / 48), i % 48 + 1, "Cliente " + i);
            reservas.add(inventario.confirmar(r.id()).id());
        }
        return reservas;
    }

    int pendientes() {
        return jdbc.queryForObject("SELECT count(*) FROM evento_outbox WHERE publicado_en IS NULL", Integer.class);
    }

    /** Vacia la cola y devuelve los mensajes recibidos. */
    List<Message> recibirTodo() {
        List<Message> mensajes = new ArrayList<>();
        Message m;
        while ((m = lector.receive(ConfigRabbit.COLA_NOTIFICACIONES, 2000)) != null) mensajes.add(m);
        return mensajes;
    }

    @Test void publicaLosPendientesConSuIdYLosMarcaPublicados() throws Exception {
        List<UUID> reservas = vender(5);
        assertEquals(5, pendientes());

        assertEquals(5, publicador(pool, conexion(RABBIT.getAmqpPort())).publicarPendientes());
        assertEquals(0, pendientes());

        List<Message> mensajes = recibirTodo();
        assertEquals(5, mensajes.size());
        Set<String> idsEventos = new HashSet<>(jdbc.queryForList("SELECT id::text FROM evento_outbox", String.class));
        ObjectMapper json = new ObjectMapper();
        for (Message m : mensajes) {
            MessageProperties p = m.getMessageProperties();
            assertTrue(idsEventos.contains(p.getMessageId()), "messageId = evento_id del outbox");
            assertEquals("ReservaConfirmada", p.getType());
            assertEquals(MessageProperties.CONTENT_TYPE_JSON, p.getContentType());
            assertEquals(MessageDeliveryMode.PERSISTENT, p.getReceivedDeliveryMode());
            var cuerpo = json.readTree(new String(m.getBody(), StandardCharsets.UTF_8));
            assertEquals(p.getMessageId(), cuerpo.get("eventoId").asText());
            assertTrue(reservas.contains(UUID.fromString(cuerpo.get("reservaId").asText())));
        }
        assertEquals(0, publicador(pool, conexion(RABBIT.getAmqpPort())).publicarPendientes(), "Nada que reenviar");
    }

    /** SKIP LOCKED: dos publicadores (dos instancias) a la vez no envian la misma fila. */
    @Test void dosPublicadoresALaVezEnvianCadaEventoUnaSolaVez() throws Exception {
        vender(300);
        try (HikariDataSource otroPool = PostgresDePrueba.nuevoPool(4)) {
            PublicadorOutbox a = publicador(pool, conexion(RABBIT.getAmqpPort()));
            PublicadorOutbox b = publicador(otroPool, conexion(RABBIT.getAmqpPort()));
            ExecutorService hilos = Executors.newFixedThreadPool(2);
            CyclicBarrier salida = new CyclicBarrier(2);
            try {
                Future<Integer> fa = hilos.submit(() -> { salida.await(5, TimeUnit.SECONDS); int t = 0, n; while ((n = a.publicarPendientes()) > 0) t += n; return t; });
                Future<Integer> fb = hilos.submit(() -> { salida.await(5, TimeUnit.SECONDS); int t = 0, n; while ((n = b.publicarPendientes()) > 0) t += n; return t; });
                int deA = fa.get(60, TimeUnit.SECONDS), deB = fb.get(60, TimeUnit.SECONDS);
                assertEquals(300, deA + deB);
                assertTrue(deA > 0 && deB > 0, "Ambos publicadores trabajaron: A=" + deA + " B=" + deB);
            } finally { hilos.shutdownNow(); }
        }
        assertEquals(0, pendientes());
        List<Message> mensajes = recibirTodo();
        assertEquals(300, mensajes.size());
        assertEquals(300, mensajes.stream().map(m -> m.getMessageProperties().getMessageId()).distinct().count(),
            "Ningun evento se envio dos veces");
    }

    /** Con RabbitMQ caido se sigue vendiendo; los eventos esperan y salen al volver. */
    @Test void conRabbitCaidoLosEventosQuedanPendientesYSalenAlVolver() throws Exception {
        int puertoCerrado;
        try (ServerSocket libre = new ServerSocket(0)) { puertoCerrado = libre.getLocalPort(); }
        PublicadorOutbox sinBroker = publicador(pool, conexion(puertoCerrado));

        vender(3);
        assertEquals(0, sinBroker.publicarPendientes());
        vender(4); // Se sigue vendiendo: la venta no depende de RabbitMQ.
        assertEquals(0, sinBroker.publicarPendientes());
        assertEquals(7, pendientes());
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM evento_outbox WHERE ultimo_error IS NULL OR intentos = 0", Integer.class));

        assertEquals(7, publicador(pool, conexion(RABBIT.getAmqpPort())).publicarPendientes());
        assertEquals(0, pendientes());
        assertEquals(7, recibirTodo().size());
    }

    /** Mensaje obligatorio: si no hay cola que lo reciba, vuelve y el evento sigue pendiente. */
    @Test void sinColaDestinoElMensajeVuelveYElEventoSiguePendiente() {
        admin.deleteQueue(ConfigRabbit.COLA_NOTIFICACIONES); // Borra tambien su enlace.
        vender(2);
        PublicadorOutbox publicador = publicador(pool, conexion(RABBIT.getAmqpPort()));
        assertEquals(0, publicador.publicarPendientes());
        assertEquals(2, pendientes());
        String error = jdbc.queryForObject("SELECT max(ultimo_error) FROM evento_outbox", String.class);
        assertTrue(error.contains("devuelto"), error);

        declararTopologia();
        assertEquals(2, publicador.publicarPendientes());
        assertEquals(2, recibirTodo().size());
    }
}
