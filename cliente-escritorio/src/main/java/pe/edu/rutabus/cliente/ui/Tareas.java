package pe.edu.rutabus.cliente.ui;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import pe.edu.rutabus.cliente.red.ErrorServidor;

/**
 * Saca el trabajo de red del hilo de Swing: cada operacion corre en el hilo "operaciones" y su
 * resultado (o su error) vuelve a Swing con invokeLater. Asi la ventana nunca se congela, ni
 * siquiera durante la demora simulada del pago al confirmar.
 */
final class Tareas {
    interface Trabajo<T> { T hacer() throws ErrorServidor; }

    private final ExecutorService operaciones = Executors.newSingleThreadExecutor(tarea -> {
        Thread hilo = new Thread(tarea, "operaciones");
        hilo.setDaemon(true);
        return hilo;
    });

    <T> void ejecutar(Trabajo<T> trabajo, Consumer<T> alTerminar, Consumer<ErrorServidor> alFallar) {
        operaciones.execute(() -> {
            try {
                T resultado = trabajo.hacer();
                SwingUtilities.invokeLater(() -> alTerminar.accept(resultado));
            } catch (ErrorServidor e) {
                SwingUtilities.invokeLater(() -> alFallar.accept(e));
            } catch (RuntimeException e) {
                ErrorServidor error = new ErrorServidor("INTERNO", e.toString());
                SwingUtilities.invokeLater(() -> alFallar.accept(error));
            }
        });
    }

    void cerrar() { operaciones.shutdownNow(); }
}
