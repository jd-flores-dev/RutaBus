package pe.edu.reservas.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import pe.edu.reservas.dominio.ErrorReserva;

@RestControllerAdvice
public class ApiErrores {
    private static final Logger LOG = LoggerFactory.getLogger(ApiErrores.class);
    public record RespuestaError(String codigo, String mensaje) {}

    @ExceptionHandler(ErrorReserva.class)
    public ResponseEntity<RespuestaError> negocio(ErrorReserva error) {
        HttpStatus estado = switch (error.tipo()) {
            case INVALIDO -> HttpStatus.BAD_REQUEST;
            case NO_ENCONTRADO -> HttpStatus.NOT_FOUND;
            case CONFLICTO -> HttpStatus.CONFLICT;
            case SATURADO -> HttpStatus.TOO_MANY_REQUESTS;
            case INTERRUMPIDO -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return ResponseEntity.status(estado).body(new RespuestaError(error.tipo().name(), error.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<RespuestaError> formato(Exception error) {
        return ResponseEntity.badRequest().body(new RespuestaError("FORMATO_INVALIDO", "Revisa los datos enviados."));
    }

    /**
     * Base de datos caida, sin conexiones libres o con un lock que no llego a tiempo.
     * Es un fallo temporal del servicio (503), no un error de programa (500), y el cliente
     * puede reintentar: ninguna operacion queda a medias porque cada una es una transaccion.
     */
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ResponseEntity<RespuestaError> baseDeDatos(Exception error) {
        LOG.warn("Base de datos no disponible: {}", error.toString());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "5")
            .body(new RespuestaError("BD_NO_DISPONIBLE",
                "El servicio no puede acceder a sus datos. Intenta nuevamente en unos segundos."));
    }
}
