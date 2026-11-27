package pe.edu.reservas.web;

import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import pe.edu.reservas.dominio.ErrorReserva;

@RestControllerAdvice
public class ApiErrores {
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
}
