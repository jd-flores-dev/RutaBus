package pe.edu.rutabus.cliente.ui;

import java.awt.*;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import javax.swing.*;
import pe.edu.rutabus.cliente.modelo.EstadoVisible;
import pe.edu.rutabus.cliente.modelo.MapaAsientos;
import pe.edu.rutabus.cliente.modelo.Reserva;

/** El bus visto desde arriba: filas de asientos con el pasillo despues de la segunda columna. */
final class PanelAsientos extends JPanel {
    private final IntConsumer alElegir;
    private final List<BotonAsiento> botones = new ArrayList<>();
    private String viajeDibujado;

    PanelAsientos(IntConsumer alElegir) {
        super(new GridBagLayout());
        this.alElegir = alElegir;
        setBackground(new Color(0xf9fbf8));
        setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createEmptyBorder(8, 8, 8, 8),
            BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(new Color(0xc9d2d4), 2, true),
                BorderFactory.createEmptyBorder(10, 16, 14, 16))));
    }

    /** Solo desde el hilo de Swing. Rehace la grilla si cambio el viaje; si no, solo repinta. */
    void mostrar(MapaAsientos mapa, int columnas, Integer seleccionado, Reserva propia) {
        if (mapa == null) {
            removeAll();
            botones.clear();
            viajeDibujado = null;
            revalidate();
            repaint();
            return;
        }
        if (!mapa.viajeId().equals(viajeDibujado) || botones.size() != mapa.capacidad()) construir(mapa, columnas);
        for (BotonAsiento b : botones) {
            EstadoVisible estado = mapa.visible(b.numero(), seleccionado, propia);
            b.estado(estado, tooltip(b.numero(), estado, mapa.venceEn(b.numero())));
        }
    }

    private void construir(MapaAsientos mapa, int columnas) {
        removeAll();
        botones.clear();
        viajeDibujado = mapa.viajeId();
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 3, 4, 3);
        JLabel frente = new JLabel("FRENTE DEL BUS", SwingConstants.CENTER);
        frente.setFont(frente.getFont().deriveFont(Font.BOLD, 10f));
        frente.setForeground(new Color(0x8b989c));
        c.gridx = 0; c.gridy = 0; c.gridwidth = columnas + 1; c.insets = new Insets(0, 0, 10, 0);
        add(frente, c);
        c.gridwidth = 1; c.insets = new Insets(4, 3, 4, 3);
        for (int n = 1; n <= mapa.capacidad(); n++) {
            int fila = (n - 1) / columnas, columna = (n - 1) % columnas;
            BotonAsiento boton = new BotonAsiento(n);
            int numero = n;
            boton.addActionListener(e -> alElegir.accept(numero));
            c.gridx = columna + (columna >= 2 ? 1 : 0); // Pasillo en la columna 2.
            c.gridy = fila + 1;
            add(boton, c);
            botones.add(boton);
        }
        c.gridx = 2; c.gridy = 1;
        add(Box.createHorizontalStrut(22), c); // Ancho del pasillo.
        revalidate();
        repaint();
    }

    private static String tooltip(int numero, EstadoVisible estado, Instant venceEn) {
        String texto = "Asiento " + numero + " · " + estado.etiqueta();
        if ((estado == EstadoVisible.PROPIO || estado == EstadoVisible.APARTADO) && venceEn != null) {
            long s = Math.max(0, Duration.between(Instant.now(), venceEn).toSeconds());
            texto += " · vence en " + Textos.reloj(s);
        }
        return texto;
    }

    /** La leyenda con los 5 estados, en filas de 3 para que entre en un panel angosto. */
    static JPanel leyenda() {
        JPanel panel = new JPanel(new GridLayout(0, 3, 10, 2));
        panel.setBorder(BorderFactory.createEmptyBorder(2, 8, 4, 8));
        panel.setOpaque(false);
        for (EstadoVisible estado : EstadoVisible.values()) {
            JLabel etiqueta = new JLabel(estado.etiqueta(), BotonAsiento.icono(estado), SwingConstants.LEFT);
            etiqueta.setIconTextGap(5);
            panel.add(etiqueta);
        }
        return panel;
    }
}
