package pe.edu.reservas.aplicacion;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import pe.edu.reservas.dominio.Modelo.Opinion;

/**
 * Donde viven las opiniones. ServicioOpiniones valida y resume; el almacen solo
 * guarda y lee. Una implementacion PostgreSQL debera mantener la misma regla
 * (una opinion por navegador y empresa) con una restriccion unica, sin locks de una JVM.
 * Recibe empresas ya validadas contra el catalogo.
 */
public interface AlmacenOpiniones {
    /**
     * Crea o reemplaza, de forma atomica, la opinion de ese navegador para esa empresa.
     * Al editar conserva el id original. Devuelve las opiniones de la empresa
     * despues del cambio, incluida la recien guardada.
     */
    List<Opinion> guardar(String empresaId, UUID clienteId, String autor, int estrellas,
                          String comentario, Instant fecha);

    /** Opiniones actuales de la empresa, en cualquier orden. */
    List<Opinion> opiniones(String empresaId);
}
