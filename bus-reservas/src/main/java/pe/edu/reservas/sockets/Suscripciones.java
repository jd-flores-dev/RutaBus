package pe.edu.reservas.sockets;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import pe.edu.reservas.dominio.Modelo.CambioAsiento;

/**
 * Quien mira cada viaje EN ESTA INSTANCIA, y reparto local de los avisos.
 *
 * Recibe cada CambioAsiento (en modo memoria, directo del inventario; con PostgreSQL, de
 * EscuchaPostgres, que oye los cambios de TODAS las instancias) y lo encola en cada conexion
 * suscrita a ese viaje. Encolar nunca espera (ConexionCliente.enviar): el hilo que avisa no se
 * bloquea aunque haya clientes lentos.
 *
 * Estructuras concurrentes: un ConcurrentHashMap de conjuntos concurrentes. Se puede recorrer un
 * conjunto mientras otra conexion se suscribe o se cierra, sin locks y sin
 * ConcurrentModificationException.
 */
public final class Suscripciones implements Consumer<CambioAsiento> {
    private final Map<String, Set<ConexionCliente>> porViaje = new ConcurrentHashMap<>();
    private final MensajesSockets mensajes;

    public Suscripciones(MensajesSockets mensajes) { this.mensajes = mensajes; }

    public void suscribir(String viajeId, ConexionCliente conexion) {
        porViaje.computeIfAbsent(viajeId, v -> ConcurrentHashMap.newKeySet()).add(conexion);
        conexion.viajes().add(viajeId);
        // Si se cerro mientras se suscribia, quitar() pudo correr antes: se deshace para no dejarla colgada.
        if (!conexion.abierta()) desuscribir(viajeId, conexion);
    }

    public void desuscribir(String viajeId, ConexionCliente conexion) {
        conexion.viajes().remove(viajeId);
        Set<ConexionCliente> conexiones = porViaje.get(viajeId);
        if (conexiones != null) conexiones.remove(conexion);
    }

    /** Al cerrar una conexion: se quita de todos sus viajes. */
    public void quitar(ConexionCliente conexion) {
        for (String viajeId : Set.copyOf(conexion.viajes())) desuscribir(viajeId, conexion);
    }

    /** Un cambio de asiento: el mensaje se arma UNA vez y se encola en cada suscriptor. */
    @Override public void accept(CambioAsiento cambio) {
        Set<ConexionCliente> conexiones = porViaje.get(cambio.viajeId());
        if (conexiones == null || conexiones.isEmpty()) return;
        String linea = mensajes.cambio(cambio);
        for (ConexionCliente conexion : conexiones) conexion.enviar(linea);
    }

    /** Pudieron perderse avisos (la escucha de PostgreSQL se corto): cada cliente debe releer. */
    public void resincronizarTodo() {
        porViaje.forEach((viajeId, conexiones) -> {
            if (conexiones.isEmpty()) return;
            String linea = mensajes.resincronizar(viajeId);
            for (ConexionCliente conexion : conexiones) conexion.enviar(linea);
        });
    }

    public int suscriptores(String viajeId) {
        Set<ConexionCliente> conexiones = porViaje.get(viajeId);
        return conexiones == null ? 0 : conexiones.size();
    }
}
