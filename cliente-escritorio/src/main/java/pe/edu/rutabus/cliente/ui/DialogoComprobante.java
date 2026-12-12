package pe.edu.rutabus.cliente.ui;

import java.awt.*;
import java.awt.print.PrinterException;
import java.text.NumberFormat;
import java.util.Locale;
import javax.swing.*;
import pe.edu.rutabus.cliente.modelo.Reserva;
import pe.edu.rutabus.cliente.modelo.Viaje;

/** Comprobante de una reserva confirmada, con opcion de imprimir (o guardar en PDF). */
final class DialogoComprobante extends JDialog {
    DialogoComprobante(Window duenio, Reserva reserva, Viaje viaje) {
        super(duenio, "Comprobante de reserva", ModalityType.APPLICATION_MODAL);
        JEditorPane hoja = new JEditorPane("text/html", html(reserva, viaje));
        hoja.setEditable(false);
        hoja.setBorder(BorderFactory.createEmptyBorder(16, 20, 16, 20));
        JButton imprimir = new JButton("Imprimir…");
        imprimir.addActionListener(e -> {
            try { hoja.print(); }
            catch (PrinterException ex) {
                JOptionPane.showMessageDialog(this, "No se pudo imprimir: " + ex.getMessage());
            }
        });
        JButton cerrar = new JButton("Cerrar");
        cerrar.addActionListener(e -> dispose());
        JPanel botones = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        botones.add(imprimir);
        botones.add(cerrar);
        add(new JScrollPane(hoja), BorderLayout.CENTER);
        add(botones, BorderLayout.SOUTH);
        setSize(460, 520);
        setLocationRelativeTo(duenio);
    }

    static String html(Reserva r, Viaje v) {
        String precio = v == null ? "—" : NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-PE")).format(v.precio());
        return "<html><body style='font-family:sans-serif;font-size:12px'>"
            + "<h2 style='margin:0'>RutaBus</h2><p style='color:#6b7a81;margin-top:2px'>Comprobante de reserva</p>"
            + "<table cellpadding='4'>"
            + fila("Código", r.id().toString())
            + fila("Pasajero", escapar(r.cliente()))
            + (v == null ? fila("Viaje", r.viajeId())
                : fila("Ruta", escapar(v.origen() + " → " + v.destino()))
                + fila("Fecha", v.fecha()) + fila("Salida", v.salida())
                + fila("Empresa", escapar(v.empresa() + " · " + v.servicio())))
            + fila("Asiento", String.valueOf(r.asiento()))
            + fila("Precio", precio)
            + fila("Estado", r.estado())
            + "</table><hr><p style='color:#9c3b2a'><b>Comprobante de reserva — no válido como boleta de venta.</b></p>"
            + "</body></html>";
    }

    private static String fila(String campo, String valor) {
        return "<tr><td style='color:#6b7a81'>" + campo + "</td><td><b>" + valor + "</b></td></tr>";
    }

    private static String escapar(String texto) {
        return texto.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
