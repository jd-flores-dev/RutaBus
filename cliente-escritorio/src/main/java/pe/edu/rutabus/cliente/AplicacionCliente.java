package pe.edu.rutabus.cliente;

import java.util.prefs.Preferences;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;
import javax.swing.UIManager;
import pe.edu.rutabus.cliente.ui.DialogoConexion;
import pe.edu.rutabus.cliente.ui.VentanaPrincipal;

/**
 * Cliente de escritorio de RutaBus (PC 2): se conecta por la red al servidor de reservas.
 *
 * Uso: java -jar rutabus-cliente-0.5.0.jar [servidor] [puertoWeb] [puertoSockets]
 * Sin argumentos, propone el ultimo servidor usado (o 127.0.0.1, 8080 y 5000).
 */
public final class AplicacionCliente {
    public static final String VERSION = "0.5.0";

    private AplicacionCliente() {}

    public static void main(String[] args) {
        // En Windows, el HttpClient de "Probar conexion" crea un socket interno en %TEMP%; si la ruta
        // tiene espacios falla con "Unable to establish loopback connection". Se usa %PUBLIC%, como
        // en INICIAR.bat, tambien cuando se abre con "java -jar" sin el .bat.
        String publica = System.getenv("PUBLIC");
        if (System.getProperty("jdk.net.unixdomain.tmpdir") == null && publica != null
                && System.getProperty("os.name", "").startsWith("Windows")) {
            System.setProperty("jdk.net.unixdomain.tmpdir", publica);
        }
        Preferences preferencias = Preferences.userNodeForPackage(AplicacionCliente.class);
        String servidor = args.length > 0 ? args[0] : preferencias.get("servidor", "127.0.0.1");
        int web = args.length > 1 ? numero(args[1], 8080) : preferencias.getInt("puertoWeb", 8080);
        int sockets = args.length > 2 ? numero(args[2], 5000) : preferencias.getInt("puertoSockets", 5000);

        // Todo lo de Swing, en el hilo de Swing.
        SwingUtilities.invokeLater(() -> {
            try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); }
            catch (Exception ignorada) { } // Si falla, queda el aspecto por defecto de Swing.
            ToolTipManager.sharedInstance().setInitialDelay(250);

            DialogoConexion.Datos datos = new DialogoConexion(new DialogoConexion.Datos(servidor, web, sockets)).elegir();
            if (datos == null) System.exit(0);
            preferencias.put("servidor", datos.servidor());
            preferencias.putInt("puertoWeb", datos.puertoWeb());
            preferencias.putInt("puertoSockets", datos.puertoSockets());

            VentanaPrincipal ventana = new VentanaPrincipal(datos.servidor(), datos.puertoSockets(), preferencias);
            ventana.setVisible(true);
            ventana.iniciar();
        });
    }

    private static int numero(String texto, int porDefecto) {
        try { return Integer.parseInt(texto.strip()); } catch (NumberFormatException e) { return porDefecto; }
    }
}
