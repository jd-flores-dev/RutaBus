package pe.edu.reservas.aplicacion;

import java.time.Clock;
import java.util.*;
import java.util.stream.Collectors;
import pe.edu.reservas.dominio.*;
import pe.edu.reservas.dominio.Modelo.*;
import pe.edu.reservas.infraestructura.CatalogoViajes;
import pe.edu.reservas.infraestructura.OpinionesEnMemoria;
import static pe.edu.reservas.dominio.ErrorReserva.Tipo.*;

/**
 * Una opinion editable por identificador de navegador y empresa; no autentica personas.
 * Valida y resume; la atomicidad de "una opinion por navegador" es del almacen.
 */
public final class ServicioOpiniones {
    private static final Set<String> EMPRESAS = CatalogoViajes.EMPRESAS.stream()
        .map(Empresa::id).collect(Collectors.toUnmodifiableSet());
    private final AlmacenOpiniones almacen;
    private final Clock reloj;

    /** Conserva el comportamiento de v0.3.0: opiniones en RAM. */
    public ServicioOpiniones(Clock reloj) {
        this(reloj, new OpinionesEnMemoria());
    }

    public ServicioOpiniones(Clock reloj, AlmacenOpiniones almacen) {
        this.reloj = Objects.requireNonNull(reloj);
        this.almacen = Objects.requireNonNull(almacen);
    }

    private String empresa(String empresaId) {
        if (empresaId == null || !EMPRESAS.contains(empresaId)) {
            throw new ErrorReserva(NO_ENCONTRADO, "La empresa no existe.");
        }
        return empresaId;
    }

    public Valoraciones consultar(String empresaId) {
        return resumen(almacen.opiniones(empresa(empresaId)));
    }

    public Valoraciones guardar(String empresaId, UUID clienteId, String autor, int estrellas, String comentario) {
        if (clienteId == null || autor == null || autor.isBlank() || autor.strip().length() > 60
                || estrellas < 1 || estrellas > 5 || comentario == null || comentario.strip().length() > 400) {
            throw new ErrorReserva(INVALIDO, "Indica tu nombre, de 1 a 5 estrellas y un comentario de hasta 400 caracteres.");
        }
        return resumen(almacen.guardar(empresa(empresaId), clienteId, autor.strip(), estrellas,
            comentario.strip(), reloj.instant()));
    }

    private static Valoraciones resumen(List<Opinion> opiniones) {
        Map<Integer, Integer> distribucion = new TreeMap<>();
        for (int i = 1; i <= 5; i++) distribucion.put(i, 0);
        int suma = 0;
        for (Opinion opinion : opiniones) {
            distribucion.merge(opinion.estrellas(), 1, Integer::sum);
            suma += opinion.estrellas();
        }
        int total = opiniones.size();
        double media = total == 0 ? 0 : Math.round(suma / (double)total * 10) / 10.0;
        List<Opinion> ultimas = opiniones.stream()
            .sorted(Comparator.comparing(Opinion::fecha).reversed()).limit(20).toList();
        return new Valoraciones(media, total, Map.copyOf(distribucion), ultimas);
    }
}
