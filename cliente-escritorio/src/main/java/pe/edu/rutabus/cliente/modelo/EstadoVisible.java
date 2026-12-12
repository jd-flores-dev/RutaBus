package pe.edu.rutabus.cliente.modelo;

/** Los 5 estados que se dibujan en el mapa, los mismos del portal web. */
public enum EstadoVisible {
    DISPONIBLE("Disponible"),
    SELECCIONADO("Tu selección"),
    PROPIO("Apartado por ti"),
    APARTADO("Apartado por otro"),
    VENDIDO("Vendido");

    private final String etiqueta;
    EstadoVisible(String etiqueta) { this.etiqueta = etiqueta; }
    public String etiqueta() { return etiqueta; }
}
