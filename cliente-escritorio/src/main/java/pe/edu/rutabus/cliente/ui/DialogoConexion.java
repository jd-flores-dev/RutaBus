package pe.edu.rutabus.cliente.ui;

import java.awt.*;
import java.util.List;
import javax.swing.*;
import pe.edu.rutabus.cliente.red.PruebaConexion;

/**
 * Primera pantalla: a que servidor conectarse. "Probar conexion" revisa por separado la web
 * (8080) y los sockets (5000) en un SwingWorker: la ventana no se congela mientras espera la red.
 */
public final class DialogoConexion extends JDialog {
    /** Lo que eligio el usuario (null: cancelo). */
    public record Datos(String servidor, int puertoWeb, int puertoSockets) {}

    private final JTextField servidor = new JTextField(18);
    private final JTextField puertoWeb = new JTextField(6);
    private final JTextField puertoSockets = new JTextField(6);
    // 6 filas: caben las dos lineas de la prueba (web y sockets) y el veredicto sin desplazarse.
    private final JTextArea resultado = new JTextArea(6, 46);
    private final JButton probar = new JButton("Probar conexión");
    private final JButton conectar = new JButton("Conectar");
    private Datos elegido;

    public DialogoConexion(Datos inicial) {
        super((Frame) null, "RutaBus · Conectar con el servidor", true);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        servidor.setText(inicial.servidor());
        puertoWeb.setText(String.valueOf(inicial.puertoWeb()));
        puertoSockets.setText(String.valueOf(inicial.puertoSockets()));
        resultado.setEditable(false);
        resultado.setLineWrap(true);
        resultado.setWrapStyleWord(true);
        resultado.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        resultado.setText("Escribe la IP de la PC servidor. En esa PC: ipconfig → \"Dirección IPv4\".\n"
            + "Si el servidor está en esta misma PC, usa 127.0.0.1.");

        JPanel campos = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;
        agregar(campos, c, 0, "IP o nombre del servidor:", servidor);
        agregar(campos, c, 1, "Puerto web y API REST:", puertoWeb);
        agregar(campos, c, 2, "Puerto de sockets TCP:", puertoSockets);

        JButton salir = new JButton("Salir");
        probar.addActionListener(e -> probar());
        conectar.addActionListener(e -> {
            Datos datos = leer();
            if (datos != null) { elegido = datos; dispose(); }
        });
        salir.addActionListener(e -> dispose());
        JPanel botones = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        botones.add(probar);
        botones.add(conectar);
        botones.add(salir);

        JLabel titulo = new JLabel("RutaBus — cliente de escritorio");
        titulo.setFont(titulo.getFont().deriveFont(Font.BOLD, 18f));
        JPanel contenido = new JPanel(new BorderLayout(8, 8));
        contenido.setBorder(BorderFactory.createEmptyBorder(14, 16, 10, 16));
        contenido.add(titulo, BorderLayout.NORTH);
        contenido.add(campos, BorderLayout.WEST);
        contenido.add(new JScrollPane(resultado), BorderLayout.SOUTH);
        add(contenido, BorderLayout.CENTER);
        add(botones, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(conectar);
        pack();
        setLocationRelativeTo(null);
    }

    private static void agregar(JPanel panel, GridBagConstraints c, int fila, String texto, JComponent campo) {
        c.gridy = fila; c.gridx = 0;
        panel.add(new JLabel(texto), c);
        c.gridx = 1;
        panel.add(campo, c);
    }

    /** Muestra el dialogo (bloquea hasta cerrarlo) y devuelve lo elegido, o null. */
    public Datos elegir() {
        setVisible(true);
        return elegido;
    }

    private Datos leer() {
        String host = servidor.getText().strip();
        if (host.isEmpty()) { resultado.setText("Escribe la IP o el nombre del servidor."); return null; }
        try {
            int web = Integer.parseInt(puertoWeb.getText().strip());
            int tcp = Integer.parseInt(puertoSockets.getText().strip());
            if (web < 1 || web > 65535 || tcp < 1 || tcp > 65535) throw new NumberFormatException();
            return new Datos(host, web, tcp);
        } catch (NumberFormatException e) {
            resultado.setText("Los puertos deben ser números entre 1 y 65535.");
            return null;
        }
    }

    private void probar() {
        Datos datos = leer();
        if (datos == null) return;
        probar.setEnabled(false);
        conectar.setEnabled(false);
        resultado.setText("Probando " + datos.servidor() + "…");
        new SwingWorker<List<String>, Void>() {
            @Override protected List<String> doInBackground() { // Hilo de fondo: aqui si se espera la red.
                PruebaConexion.Resultado web = PruebaConexion.web(datos.servidor(), datos.puertoWeb());
                PruebaConexion.Resultado tcp = PruebaConexion.sockets(datos.servidor(), datos.puertoSockets());
                return List.of(
                    (web.correcto() ? "✔ " : "✘ ") + "Web y API REST (" + datos.puertoWeb() + "): " + web.detalle(),
                    (tcp.correcto() ? "✔ " : "✘ ") + "Sockets TCP (" + datos.puertoSockets() + "): " + tcp.detalle(),
                    web.correcto() && tcp.correcto() ? "Todo listo: pulsa Conectar."
                        : "Revisa en la PC servidor: HTTP_ESCUCHA=0.0.0.0 y scripts\\abrir-red-local.ps1 (firewall).");
            }
            @Override protected void done() { // De vuelta en el hilo de Swing.
                try { resultado.setText(String.join("\n", get())); }
                catch (Exception e) { resultado.setText("No se pudo probar: " + e.getMessage()); }
                probar.setEnabled(true);
                conectar.setEnabled(true);
            }
        }.execute();
    }
}
