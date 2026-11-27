package pe.edu.notificaciones;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Worker de notificaciones de RutaBus: proceso independiente de las instancias de reservas.
 * Solo se comunica con ellas por RabbitMQ (evento ReservaConfirmada) y tiene su propia base.
 */
@SpringBootApplication
public class WorkerApplication {
    public static final String VERSION = "0.4.0";

    public static void main(String[] args) {
        SpringApplication.run(WorkerApplication.class, args);
    }
}
