package pe.edu.reservas.aplicacion;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import pe.edu.reservas.dominio.*;
import pe.edu.reservas.dominio.Modelo.*;
import pe.edu.reservas.infraestructura.CatalogoViajes;
import static pe.edu.reservas.dominio.ErrorReserva.Tipo.*;

/** Una opinion editable por identificador de navegador y empresa; no autentica personas. */
public final class ServicioOpiniones {
    private static final class Libro {
        final ReentrantLock lock = new ReentrantLock();
        final Map<UUID, Opinion> porCliente = new HashMap<>();
    }
    private final Map<String, Libro> libros = new ConcurrentHashMap<>();
    private final Clock reloj;

    public ServicioOpiniones(Clock reloj) {
        this.reloj = reloj;
        CatalogoViajes.EMPRESAS.forEach(e -> libros.put(e.id(), new Libro()));
    }

    private Libro libro(String empresaId) {
        Libro libro = empresaId == null ? null : libros.get(empresaId);
        if (libro == null) throw new ErrorReserva(NO_ENCONTRADO, "La empresa no existe.");
        return libro;
    }

    public Valoraciones consultar(String empresaId) {
        Libro libro = libro(empresaId);
        libro.lock.lock();
        try { return resumen(libro); }
        finally { libro.lock.unlock(); }
    }

    public Valoraciones guardar(String empresaId, UUID clienteId, String autor, int estrellas, String comentario) {
        if (clienteId == null || autor == null || autor.isBlank() || autor.strip().length() > 60
                || estrellas < 1 || estrellas > 5 || comentario == null || comentario.strip().length() > 400) {
            throw new ErrorReserva(INVALIDO, "Indica tu nombre, de 1 a 5 estrellas y un comentario de hasta 400 caracteres.");
        }
        Libro libro = libro(empresaId);
        libro.lock.lock();
        try {
            Opinion anterior = libro.porCliente.get(clienteId);
            UUID id = anterior == null ? UUID.randomUUID() : anterior.id();
            libro.porCliente.put(clienteId, new Opinion(id, autor.strip(), estrellas, comentario.strip(), reloj.instant()));
            return resumen(libro);
        } finally { libro.lock.unlock(); }
    }

    private Valoraciones resumen(Libro libro) {
        Map<Integer, Integer> distribucion = new TreeMap<>();
        for (int i = 1; i <= 5; i++) distribucion.put(i, 0);
        int suma = 0;
        for (Opinion opinion : libro.porCliente.values()) {
            distribucion.merge(opinion.estrellas(), 1, Integer::sum);
            suma += opinion.estrellas();
        }
        int total = libro.porCliente.size();
        double media = total == 0 ? 0 : Math.round(suma / (double)total * 10) / 10.0;
        List<Opinion> ultimas = libro.porCliente.values().stream()
            .sorted(Comparator.comparing(Opinion::fecha).reversed()).limit(20).toList();
        return new Valoraciones(media, total, Map.copyOf(distribucion), ultimas);
    }
}
