package pe.edu.reservas.infraestructura;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import pe.edu.reservas.aplicacion.AlmacenOpiniones;
import pe.edu.reservas.dominio.Modelo.Opinion;

/**
 * Almacen en RAM: se pierde al reiniciar y no se comparte entre instancias.
 * Un ReentrantLock por empresa protege la regla compuesta de buscar la opinion
 * anterior y reemplazarla, y la lectura de una foto coherente del libro.
 */
public final class OpinionesEnMemoria implements AlmacenOpiniones {
    private static final class Libro {
        final ReentrantLock lock = new ReentrantLock();
        final Map<UUID, Opinion> porCliente = new HashMap<>();
    }
    private final Map<String, Libro> libros = new ConcurrentHashMap<>();

    public OpinionesEnMemoria() {
        CatalogoViajes.EMPRESAS.forEach(e -> libros.put(e.id(), new Libro()));
    }

    private Libro libro(String empresaId) {
        Libro libro = libros.get(empresaId);
        if (libro == null) throw new IllegalArgumentException("Empresa sin validar: " + empresaId);
        return libro;
    }

    @Override public List<Opinion> guardar(String empresaId, UUID clienteId, String autor, int estrellas,
                                           String comentario, Instant fecha) {
        Libro libro = libro(empresaId);
        libro.lock.lock();
        try {
            // SECCION CRITICA: consultar la anterior + reemplazar + leer la foto.
            Opinion anterior = libro.porCliente.get(clienteId);
            UUID id = anterior == null ? UUID.randomUUID() : anterior.id();
            libro.porCliente.put(clienteId, new Opinion(id, autor, estrellas, comentario, fecha));
            return List.copyOf(libro.porCliente.values());
        } finally { libro.lock.unlock(); }
    }

    @Override public List<Opinion> opiniones(String empresaId) {
        Libro libro = libro(empresaId);
        libro.lock.lock();
        try { return List.copyOf(libro.porCliente.values()); }
        finally { libro.lock.unlock(); }
    }
}
