package pe.edu.rutabus.cliente.red;

/**
 * Un pedido que no se pudo completar. El codigo es el del servidor (CONFLICTO, SATURADO,
 * BD_NO_DISPONIBLE, INVALIDO, NO_ENCONTRADO...) o uno propio del cliente cuando ni siquiera
 * hubo respuesta (SERVIDOR_INALCANZABLE, SIN_RESPUESTA).
 */
public final class ErrorServidor extends Exception {
    public static final String INALCANZABLE = "SERVIDOR_INALCANZABLE";
    public static final String SIN_RESPUESTA = "SIN_RESPUESTA";

    private final String codigo;

    public ErrorServidor(String codigo, String mensaje) {
        super(mensaje);
        this.codigo = codigo;
    }

    public String codigo() { return codigo; }
}
