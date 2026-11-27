package pe.edu.reservas;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ReservasApplication {
    public static final String VERSION = "0.3.0";
    public static void main(String[] args) {
        SpringApplication.run(ReservasApplication.class, args);
    }
}
