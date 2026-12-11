package pe.edu.rutabus.cliente.ui;

import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import javax.swing.Icon;
import javax.swing.JButton;
import pe.edu.rutabus.cliente.modelo.EstadoVisible;

/**
 * Un asiento del mapa, dibujado a mano para que se vea igual con cualquier aspecto de Swing.
 * Igual que el portal, cada estado se distingue tambien por la FORMA, no solo por el color:
 * Tu seleccion (✓), Apartado por ti (borde grueso e insignia "TÚ"), Apartado por otro (borde
 * discontinuo) y Vendido (rayado y numero tachado).
 */
final class BotonAsiento extends JButton {
    static final Color TINTA = new Color(0x182e3a);
    static final Color BORDE = new Color(0xa7b9bd);
    static final Color AZUL = new Color(0x1b596d);
    static final Color AZUL_BORDE = new Color(0x123e50);
    static final Color APARTADO_FONDO = new Color(0xfbdfb8);
    static final Color APARTADO_BORDE = new Color(0xb98a4a);
    static final Color APARTADO_TINTA = new Color(0x6e522f);
    static final Color VENDIDO_FONDO = new Color(0xe1e6e7);
    static final Color VENDIDO_BORDE = new Color(0xb9c3c6);
    static final Color VENDIDO_TINTA = new Color(0x7d8a8e);

    private final int numero;
    private EstadoVisible estado = EstadoVisible.DISPONIBLE;

    BotonAsiento(int numero) {
        super(String.valueOf(numero));
        this.numero = numero;
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setOpaque(false);
        setPreferredSize(new Dimension(48, 42));
        setFont(getFont().deriveFont(Font.BOLD, 12f));
    }

    int numero() { return numero; }
    EstadoVisible estado() { return estado; }

    /**
     * Se llama cada segundo para todos los asientos (para el "vence en" del tooltip): solo se toca
     * lo que cambio. Cambiar el cursor o el nombre accesible sin necesidad dispara eventos que,
     * con un lector de pantalla o el puente de accesibilidad activos, ocupan el hilo de Swing.
     */
    void estado(EstadoVisible nuevo, String tooltip) {
        if (!tooltip.equals(getToolTipText())) setToolTipText(tooltip);
        if (nuevo == estado && getAccessibleContext().getAccessibleName() != null
                && getAccessibleContext().getAccessibleName().startsWith("Asiento")) return;
        estado = nuevo;
        boolean elegible = nuevo == EstadoVisible.DISPONIBLE || nuevo == EstadoVisible.SELECCIONADO;
        setCursor(Cursor.getPredefinedCursor(elegible ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
        getAccessibleContext().setAccessibleName("Asiento " + numero + ", " + nuevo.etiqueta().toLowerCase());
        repaint();
    }

    @Override protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        pintar(g2, estado, 3, 7, getWidth() - 6, getHeight() - 10, String.valueOf(numero), getFont());
        if (isFocusOwner()) {
            g2.setColor(AZUL);
            g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 1f, new float[]{2f, 2f}, 0));
            g2.drawRoundRect(0, 4, getWidth() - 1, getHeight() - 5, 12, 12);
        }
        g2.dispose();
    }

    /** Dibuja un asiento en el rectangulo dado. Lo usan el boton y los iconos de la leyenda. */
    static void pintar(Graphics2D g, EstadoVisible estado, int x, int y, int w, int h, String texto, Font fuente) {
        RoundRectangle2D forma = new RoundRectangle2D.Float(x, y, w, h, Math.min(12, w / 2f), Math.min(12, h / 2f));
        Color fondo, borde, tinta;
        float grosor = 1.5f;
        Stroke linea;
        switch (estado) {
            case SELECCIONADO -> { fondo = AZUL; borde = AZUL_BORDE; tinta = Color.WHITE; grosor = 2f; }
            case PROPIO -> { fondo = APARTADO_FONDO; borde = AZUL; tinta = APARTADO_TINTA; grosor = 3f; }
            case APARTADO -> { fondo = APARTADO_FONDO; borde = APARTADO_BORDE; tinta = APARTADO_TINTA; }
            case VENDIDO -> { fondo = VENDIDO_FONDO; borde = VENDIDO_BORDE; tinta = VENDIDO_TINTA; }
            default -> { fondo = Color.WHITE; borde = BORDE; tinta = TINTA; }
        }
        linea = estado == EstadoVisible.APARTADO
            ? new BasicStroke(grosor, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 1f, new float[]{4f, 3f}, 0)
            : new BasicStroke(grosor);
        g.setColor(fondo);
        g.fill(forma);
        if (estado == EstadoVisible.VENDIDO) { // Rayado diagonal.
            Shape recorte = g.getClip();
            g.clip(forma);
            g.setColor(VENDIDO_BORDE);
            g.setStroke(new BasicStroke(1f));
            for (int d = -h; d < w; d += 6) g.drawLine(x + d, y + h, x + d + h, y);
            g.setClip(recorte);
        }
        g.setColor(borde);
        g.setStroke(linea);
        g.draw(forma);

        if (texto != null && fuente != null) {
            g.setFont(fuente);
            FontMetrics fm = g.getFontMetrics();
            int tx = x + (w - fm.stringWidth(texto)) / 2;
            int ty = y + (h + fm.getAscent() - fm.getDescent()) / 2;
            g.setColor(tinta);
            g.drawString(texto, tx, ty);
            if (estado == EstadoVisible.VENDIDO) { // Numero tachado.
                g.setStroke(new BasicStroke(1.3f));
                int medio = ty - fm.getAscent() / 3;
                g.drawLine(tx - 2, medio, tx + fm.stringWidth(texto) + 2, medio);
            }
        }
        if (estado == EstadoVisible.SELECCIONADO) {
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.DIALOG, Font.BOLD, Math.max(8, h / 4)));
            g.drawString("✓", x + w - Math.max(9, w / 4), y + Math.max(9, h / 3));
        }
        if (estado == EstadoVisible.PROPIO && fuente != null) { // Insignia "TÚ" sobre el borde superior.
            Font chica = new Font(Font.DIALOG, Font.BOLD, 9);
            g.setFont(chica);
            FontMetrics fm = g.getFontMetrics();
            int bw = fm.stringWidth("TÚ") + 8, bh = fm.getHeight();
            int bx = x + (w - bw) / 2, by = y - bh / 2 - 1;
            g.setColor(AZUL);
            g.fillRoundRect(bx, by, bw, bh, 6, 6);
            g.setColor(Color.WHITE);
            g.drawString("TÚ", bx + 4, by + fm.getAscent());
        }
    }

    /** Icono de la leyenda: el mismo dibujo, en chico. */
    static Icon icono(EstadoVisible estado) {
        return new Icon() {
            @Override public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                pintar(g2, estado, x + 1, y + 1, 16, 16, null, null);
                if (estado == EstadoVisible.PROPIO) {
                    g2.setColor(AZUL);
                    g2.setFont(new Font(Font.DIALOG, Font.BOLD, 8));
                    g2.drawString("TÚ", x + 3, y + 13);
                }
                g2.dispose();
            }
            @Override public int getIconWidth() { return 18; }
            @Override public int getIconHeight() { return 18; }
        };
    }
}
