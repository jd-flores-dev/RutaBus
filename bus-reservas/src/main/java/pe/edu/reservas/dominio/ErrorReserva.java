package pe.edu.reservas.dominio;

/** Error de negocio, independiente de Spring y de HTTP. */
public class ErrorReserva extends RuntimeException {
    public enum Tipo { INVALIDO, NO_ENCONTRADO, CONFLICTO, SATURADO, INTERRUMPIDO }
    private final Tipo tipo;

    public ErrorReserva(Tipo tipo, String mensaje) {
        super(mensaje);
        this.tipo = tipo;
    }

    public Tipo tipo() { return tipo; }
}
