package pe.edu.notificaciones;

/**
 * El mensaje no se puede procesar nunca (JSON roto, campos faltantes, id inconsistente).
 * Reintentarlo no sirve: va directo a la cola de errores (DLQ) sin detener al worker.
 */
public class MensajeInvalidoException extends RuntimeException {
    public MensajeInvalidoException(String mensaje) { super(mensaje); }
    public MensajeInvalidoException(String mensaje, Throwable causa) { super(mensaje, causa); }
}
