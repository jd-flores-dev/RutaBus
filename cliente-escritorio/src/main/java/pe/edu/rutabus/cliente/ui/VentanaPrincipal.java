package pe.edu.rutabus.cliente.ui;

import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.prefs.Preferences;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import pe.edu.rutabus.cliente.modelo.MapaAsientos;
import pe.edu.rutabus.cliente.modelo.Reserva;
import pe.edu.rutabus.cliente.modelo.Viaje;
import pe.edu.rutabus.cliente.red.ClienteRutaBus;
import pe.edu.rutabus.cliente.red.ErrorServidor;
import pe.edu.rutabus.cliente.ui.Textos.Operacion;

/**
 * Ventana principal: viajes a la izquierda, mapa de asientos al centro y la reserva a la derecha.
 *
 * Regla de hilos: TODO el estado de esta clase (viajes, mapa, seleccion, reserva) lo toca solo el
 * hilo de Swing. Lo que llega de la red (avisos, cambios de conexion) entra por invokeLater, y lo
 * que va a la red sale por {@link Tareas} (hilo "operaciones"). Por eso no hay locks aqui.
 */
public final class VentanaPrincipal extends JFrame implements ClienteRutaBus.Oyente {
    private static final Color VERDE = new Color(0x2e7d4f);
    private static final Color AMBAR = new Color(0xb26a00);
    private static final Color ROJO = new Color(0xb3261e);
    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final NumberFormat SOLES = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-PE"));

    private final ClienteRutaBus cliente;
    private final Preferences preferencias;
    private final Tareas tareas = new Tareas();

    // Estado (solo hilo de Swing).
    private List<Viaje> viajes = List.of();
    private Viaje viaje;
    private MapaAsientos mapa;
    private Integer seleccionado;
    private Reserva reserva;
    private Viaje viajeDeLaReserva;
    private boolean conectado;
    private boolean ocupado;
    private boolean consultandoVencimiento;

    // Componentes.
    private final JLabel estadoConexion = new JLabel();
    private final JLabel ultimoAviso = new JLabel(" ");
    private final JComboBox<String> filtroDestino = new JComboBox<>();
    private final JComboBox<String> filtroFecha = new JComboBox<>();
    private final ModeloViajes modeloViajes = new ModeloViajes();
    private final JTable tablaViajes = new JTable(modeloViajes);
    private final JLabel tituloViaje = new JLabel("Elige un viaje de la lista");
    private final JLabel detalleViaje = new JLabel(" ");
    private final PanelAsientos panelAsientos = new PanelAsientos(this::elegirAsiento);
    private final JTextField pasajero = new JTextField(16);
    private final JButton apartar = new JButton("Apartar asiento");
    private final JButton confirmar = new JButton("Confirmar y pagar");
    private final JButton liberar = new JButton("Liberar asiento");
    private final JButton comprobante = new JButton("Ver comprobante");
    private final JLabel resumenReserva = new JLabel(" ");
    private final JLabel cuentaRegresiva = new JLabel(" ", SwingConstants.CENTER);
    private final JLabel mensaje = new JLabel(" ");

    public VentanaPrincipal(String servidor, int puertoSockets, Preferences preferencias) {
        super("RutaBus · cliente de escritorio");
        this.preferencias = preferencias;
        this.cliente = new ClienteRutaBus(servidor, puertoSockets, ClienteRutaBus.Opciones.normales(), this);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { salir(); }
        });
        construir();
        actualizarControles();
        new javax.swing.Timer(1000, e -> cadaSegundo()).start();
        setSize(1180, 720);
        setMinimumSize(new Dimension(980, 600));
        setLocationRelativeTo(null);
    }

    /** Arranca la conexion. Si al cerrar la vez anterior quedaba una reserva apartada, la recupera. */
    public void iniciar() {
        String guardada = preferencias.get("reservaPendiente", null);
        if (guardada != null) {
            preferencias.remove("reservaPendiente"); // Se consume: otra ventana abierta despues no la toma.
            try { cliente.recordarReserva(UUID.fromString(guardada)); } catch (IllegalArgumentException ignorada) { }
        }
        cliente.iniciar();
    }

    // ---- Construccion de la ventana ---------------------------------------------------------

    private void construir() {
        // Barra superior: conexion e instancia que atiende.
        JPanel barra = new JPanel(new BorderLayout(12, 0));
        barra.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        JLabel marca = new JLabel("RutaBus");
        marca.setFont(marca.getFont().deriveFont(Font.BOLD, 18f));
        estadoConexion.setFont(estadoConexion.getFont().deriveFont(Font.BOLD));
        JButton recargar = new JButton("Actualizar viajes");
        recargar.addActionListener(e -> cargarViajes());
        barra.add(marca, BorderLayout.WEST);
        barra.add(estadoConexion, BorderLayout.CENTER);
        barra.add(recargar, BorderLayout.EAST);

        // Izquierda: viajes con filtros.
        filtroDestino.addActionListener(e -> filtrar());
        filtroFecha.addActionListener(e -> filtrar());
        filtroDestino.setPrototypeDisplayValue("Huancayo  ");
        filtroFecha.setPrototypeDisplayValue("2026-12-31");
        JPanel filtros = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        filtros.add(new JLabel("Destino:"));
        filtros.add(filtroDestino);
        filtros.add(new JLabel("Fecha:"));
        filtros.add(filtroFecha);
        tablaViajes.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        tablaViajes.setRowHeight(24);
        tablaViajes.setAutoCreateRowSorter(true);
        tablaViajes.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) viajeElegido();
        });
        int[] anchos = {50, 125, 80, 95, 75, 65};
        for (int i = 0; i < anchos.length; i++) tablaViajes.getColumnModel().getColumn(i).setPreferredWidth(anchos[i]);
        JPanel izquierda = new JPanel(new BorderLayout(0, 6));
        izquierda.setBorder(BorderFactory.createTitledBorder("Viajes"));
        izquierda.add(filtros, BorderLayout.NORTH);
        izquierda.add(new JScrollPane(tablaViajes), BorderLayout.CENTER);
        izquierda.setPreferredSize(new Dimension(470, 400));

        // Centro: mapa de asientos.
        tituloViaje.setFont(tituloViaje.getFont().deriveFont(Font.BOLD, 15f));
        JPanel cabecera = new JPanel(new GridLayout(2, 1));
        cabecera.add(tituloViaje);
        cabecera.add(detalleViaje);
        JPanel centro = new JPanel(new BorderLayout(0, 6));
        centro.setBorder(BorderFactory.createTitledBorder("Asientos (se actualizan solos)"));
        centro.add(cabecera, BorderLayout.NORTH);
        JPanel envoltorio = new JPanel(new GridBagLayout());
        envoltorio.add(panelAsientos);
        centro.add(new JScrollPane(envoltorio), BorderLayout.CENTER);
        centro.add(PanelAsientos.leyenda(), BorderLayout.SOUTH);

        // Derecha: la reserva.
        JPanel derecha = new JPanel();
        derecha.setLayout(new BoxLayout(derecha, BoxLayout.Y_AXIS));
        derecha.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder("Tu reserva"),
            BorderFactory.createEmptyBorder(4, 8, 8, 8)));
        derecha.setPreferredSize(new Dimension(270, 400));
        JLabel etiquetaPasajero = new JLabel("Nombre del pasajero:");
        etiquetaPasajero.setLabelFor(pasajero);
        pasajero.setMaximumSize(new Dimension(Integer.MAX_VALUE, pasajero.getPreferredSize().height));
        pasajero.setText(preferencias.get("pasajero", ""));
        cuentaRegresiva.setFont(cuentaRegresiva.getFont().deriveFont(Font.BOLD, 30f));
        apartar.addActionListener(e -> apartar());
        confirmar.addActionListener(e -> confirmar());
        liberar.addActionListener(e -> liberar());
        comprobante.addActionListener(e -> mostrarComprobante());
        for (JComponent c : new JComponent[]{etiquetaPasajero, pasajero, apartar, resumenReserva, cuentaRegresiva,
                confirmar, liberar, comprobante, mensaje}) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            if (c instanceof JButton b) b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
        }
        cuentaRegresiva.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        derecha.add(etiquetaPasajero);
        derecha.add(Box.createVerticalStrut(4));
        derecha.add(pasajero);
        derecha.add(Box.createVerticalStrut(10));
        derecha.add(apartar);
        derecha.add(Box.createVerticalStrut(14));
        derecha.add(resumenReserva);
        derecha.add(cuentaRegresiva);
        derecha.add(Box.createVerticalStrut(6));
        derecha.add(confirmar);
        derecha.add(Box.createVerticalStrut(6));
        derecha.add(liberar);
        derecha.add(Box.createVerticalStrut(6));
        derecha.add(comprobante);
        derecha.add(Box.createVerticalStrut(14));
        derecha.add(mensaje);
        derecha.add(Box.createVerticalGlue());

        // Abajo: el ultimo aviso en vivo, para ver que llegan.
        ultimoAviso.setBorder(BorderFactory.createEmptyBorder(4, 12, 6, 12));
        ultimoAviso.setForeground(new Color(0x56656b));

        JSplitPane division = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, izquierda, centro);
        division.setResizeWeight(0.35);
        division.setDividerLocation(470); // Que se lean las 6 columnas sin cortes.
        division.setBorder(null);
        JPanel cuerpo = new JPanel(new BorderLayout(8, 0));
        cuerpo.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        cuerpo.add(division, BorderLayout.CENTER);
        cuerpo.add(derecha, BorderLayout.EAST);
        add(barra, BorderLayout.NORTH);
        add(cuerpo, BorderLayout.CENTER);
        add(ultimoAviso, BorderLayout.SOUTH);
    }

    // ---- Lo que llega de la red (hilos "lector-socket" y "reconexion") ------------------------
    // Cada metodo solo pasa el trabajo a Swing: nunca toca el estado desde el hilo de red.

    @Override public void estado(ClienteRutaBus.Estado estado, String detalle) {
        SwingUtilities.invokeLater(() -> cambioDeConexion(estado, detalle));
    }

    @Override public void cambioAsiento(String viajeId, int asiento, String estado, Instant venceEn) {
        SwingUtilities.invokeLater(() -> aplicarCambio(viajeId, asiento, estado, venceEn));
    }

    @Override public void mapaCompleto(MapaAsientos nuevo) {
        SwingUtilities.invokeLater(() -> {
            if (viaje == null || !viaje.id().equals(nuevo.viajeId())) return; // Ya se cambio de viaje.
            mapa = nuevo;
            if (seleccionado != null && !"DISPONIBLE".equals(mapa.estado(seleccionado))) seleccionado = null;
            pintarMapa();
        });
    }

    @Override public void reservaActualizada(Reserva r) {
        SwingUtilities.invokeLater(() -> recuperarReserva(r));
    }

    @Override public void aviso(String codigo, String texto) {
        SwingUtilities.invokeLater(() -> mostrarMensaje(Textos.error(new ErrorServidor(codigo, texto), Operacion.OTRA), ROJO));
    }

    // ---- Reacciones (hilo de Swing) ---------------------------------------------------------

    private void cambioDeConexion(ClienteRutaBus.Estado estado, String detalle) {
        switch (estado) {
            case CONECTANDO -> pintarConexion("○ Conectando con " + detalle + "…", AMBAR);
            case CONECTADO -> {
                boolean primeraVez = !conectado && viajes.isEmpty();
                conectado = true;
                pintarConexion("● Conectado · te atiende " + detalle + " · " + cliente.servidor(), VERDE);
                if (primeraVez) cargarViajes();
                else if (mensaje.getForeground() == ROJO) mostrarMensaje("Conexión recuperada.", VERDE);
            }
            case RECONECTANDO -> {
                conectado = false;
                pintarConexion("◌ Reconectando… (" + detalle + ")", ROJO);
            }
            case CERRADO -> {
                conectado = false;
                pintarConexion("○ Desconectado", ROJO);
            }
        }
        actualizarControles();
    }

    private void pintarConexion(String texto, Color color) {
        estadoConexion.setText(texto);
        estadoConexion.setForeground(color);
    }

    private void aplicarCambio(String viajeId, int asiento, String estado, Instant venceEn) {
        ultimoAviso.setText("Aviso en vivo " + LocalTime.now().format(HORA) + " · viaje " + viajeId
            + " · asiento " + asiento + " → " + estado.toLowerCase());
        if (mapa != null && mapa.aplicar(viajeId, asiento, estado, venceEn)) {
            if (seleccionado != null && seleccionado == asiento && !"DISPONIBLE".equals(estado)) {
                boolean esMio = reserva != null && reserva.viajeId().equals(viajeId) && reserva.asiento() == asiento;
                if (!esMio) mostrarMensaje("El asiento " + asiento + " que habías elegido acaba de ser apartado por otro pasajero.", AMBAR);
                seleccionado = null;
            }
            pintarMapa();
        }
        // Mi asiento volvio a quedar libre sin que yo lo liberara: la reserva vencio.
        if (reserva != null && reserva.retenida() && reserva.viajeId().equals(viajeId) && reserva.asiento() == asiento
                && "DISPONIBLE".equals(estado) && !ocupado) {
            consultarReserva();
        }
    }

    private void recuperarReserva(Reserva r) {
        boolean eraDesconocida = reserva == null;
        reserva = r;
        if (eraDesconocida && r.retenida()) {
            viajeDeLaReserva = buscarViaje(r.viajeId());
            mostrarMensaje("Se recuperó tu reserva en curso del asiento " + r.asiento() + ".", VERDE);
            seleccionarViaje(r.viajeId());
        } else if (!r.retenida() && !r.confirmada()) {
            mostrarMensaje(r.estado().equals("EXPIRADA") ? "Tu reserva venció mientras no había conexión."
                : "Tu reserva ya no está vigente (" + r.estado().toLowerCase() + ").", AMBAR);
        }
        pintarMapa();
        actualizarControles();
    }

    private void cadaSegundo() {
        if (reserva != null && reserva.retenida() && reserva.venceEn() != null) {
            long s = Math.max(0, Duration.between(Instant.now(), reserva.venceEn()).toSeconds());
            cuentaRegresiva.setText(Textos.reloj(s));
            cuentaRegresiva.setForeground(s <= 15 ? ROJO : BotonAsiento.TINTA);
            // Vencio: el servidor la libera en ~1 s; se consulta para mostrar el estado real.
            if (s == 0 && conectado && !ocupado) consultarReserva();
        }
        if (mapa != null) pintarMapa(); // Refresca los "vence en" de los tooltips.
    }

    // ---- Acciones del usuario (hilo de Swing; la red va por Tareas) ---------------------------

    private void cargarViajes() {
        if (!conectado) return;
        tareas.ejecutar(cliente::viajes, lista -> {
            viajes = lista;
            String destino = (String) filtroDestino.getSelectedItem(), fecha = (String) filtroFecha.getSelectedItem();
            llenar(filtroDestino, "Todos", lista.stream().map(Viaje::destino).distinct().sorted().toList(), destino);
            llenar(filtroFecha, "Todas", lista.stream().map(Viaje::fecha).distinct().sorted().toList(), fecha);
            filtrar();
            if (reserva != null && viajeDeLaReserva == null) viajeDeLaReserva = buscarViaje(reserva.viajeId());
            if (reserva != null && reserva.retenida() && viaje == null) seleccionarViaje(reserva.viajeId());
        }, e -> mostrarMensaje(Textos.error(e, Operacion.OTRA), ROJO));
    }

    private static void llenar(JComboBox<String> combo, String todos, List<String> valores, String elegido) {
        ActionListenerSuspendido.sin(combo, () -> {
            combo.removeAllItems();
            combo.addItem(todos);
            valores.forEach(combo::addItem);
            combo.setSelectedItem(elegido != null && valores.contains(elegido) ? elegido : todos);
        });
    }

    private void filtrar() {
        String destino = (String) filtroDestino.getSelectedItem(), fecha = (String) filtroFecha.getSelectedItem();
        String actual = viaje == null ? null : viaje.id();
        modeloViajes.mostrar(viajes.stream()
            .filter(v -> destino == null || destino.equals("Todos") || v.destino().equals(destino))
            .filter(v -> fecha == null || fecha.equals("Todas") || v.fecha().equals(fecha))
            .toList());
        if (actual != null) seleccionarFila(actual);
    }

    private void seleccionarViaje(String viajeId) {
        if (viajes.isEmpty()) return; // Se hara al cargar los viajes.
        if (!seleccionarFila(viajeId)) { // Oculto por los filtros: se quitan.
            filtroDestino.setSelectedIndex(0);
            filtroFecha.setSelectedIndex(0);
            seleccionarFila(viajeId);
        }
    }

    private boolean seleccionarFila(String viajeId) {
        int fila = modeloViajes.fila(viajeId);
        if (fila < 0) return false;
        int vista = tablaViajes.convertRowIndexToView(fila);
        tablaViajes.getSelectionModel().setSelectionInterval(vista, vista);
        tablaViajes.scrollRectToVisible(tablaViajes.getCellRect(vista, 0, true));
        return true;
    }

    private void viajeElegido() {
        int vista = tablaViajes.getSelectedRow();
        if (vista < 0) return;
        Viaje elegido = modeloViajes.viaje(tablaViajes.convertRowIndexToModel(vista));
        if (viaje != null && viaje.id().equals(elegido.id())) return;
        viaje = elegido;
        mapa = null;
        seleccionado = null;
        tituloViaje.setText(elegido.origen() + " → " + elegido.destino() + " · " + elegido.fecha() + " " + elegido.salida());
        detalleViaje.setText(elegido.empresa() + " · " + elegido.servicio() + " · " + SOLES.format(elegido.precio())
            + " · llega " + elegido.llegadaCorta() + " · cargando asientos…");
        pintarMapa();
        tareas.ejecutar(() -> { cliente.mirar(elegido.id()); return null; }, nada -> { },
            e -> mostrarMensaje(Textos.error(e, Operacion.OTRA), ROJO));
    }

    private void elegirAsiento(int numero) {
        if (mapa == null || !"DISPONIBLE".equals(mapa.estado(numero))) return; // Apartado, vendido o propio.
        seleccionado = seleccionado != null && seleccionado == numero ? null : numero;
        pintarMapa();
        actualizarControles();
    }

    private void apartar() {
        String nombre = pasajero.getText().strip();
        if (nombre.isEmpty()) {
            mostrarMensaje("Escribe el nombre del pasajero.", AMBAR);
            pasajero.requestFocusInWindow();
            return;
        }
        if (viaje == null || seleccionado == null) return;
        preferencias.put("pasajero", nombre);
        Viaje enViaje = viaje;
        int asiento = seleccionado;
        operar("Apartando el asiento " + asiento + "…", () -> cliente.retener(enViaje.id(), asiento, nombre), r -> {
            reserva = r;
            viajeDeLaReserva = enViaje;
            seleccionado = null;
            if (mapa != null) mapa.aplicar(r.viajeId(), r.asiento(), "RETENIDO", r.venceEn());
            mostrarMensaje("Asiento " + asiento + " apartado. Confírmalo antes de que termine el tiempo.", VERDE);
        }, Operacion.APARTAR);
    }

    private void confirmar() {
        if (reserva == null || !reserva.retenida()) return;
        UUID id = reserva.id();
        operar("Procesando el pago…", () -> cliente.confirmar(id), r -> {
            reserva = r;
            mostrarMensaje("¡Reserva confirmada! Código " + r.codigoCorto() + ".", VERDE);
            mostrarComprobante();
        }, Operacion.CONFIRMAR);
    }

    private void liberar() {
        if (reserva == null || !reserva.retenida()) return;
        UUID id = reserva.id();
        operar("Liberando el asiento…", () -> cliente.cancelar(id), r -> {
            reserva = null;
            viajeDeLaReserva = null;
            cliente.recordarReserva(null);
            mostrarMensaje("Asiento " + r.asiento() + " liberado.", VERDE);
        }, Operacion.LIBERAR);
    }

    private void consultarReserva() {
        if (consultandoVencimiento || reserva == null) return;
        consultandoVencimiento = true;
        UUID id = reserva.id();
        tareas.ejecutar(() -> cliente.consultar(id), r -> {
            consultandoVencimiento = false;
            if (reserva == null || !reserva.id().equals(r.id())) return;
            reserva = r;
            if (r.estado().equals("EXPIRADA")) {
                mostrarMensaje("Se acabó el tiempo: el asiento " + r.asiento() + " fue liberado. Puedes apartar otro.", AMBAR);
                cliente.recordarReserva(null);
            }
            pintarMapa();
            actualizarControles();
        }, e -> consultandoVencimiento = false);
    }

    /** Una operacion con la ventana viva: botones deshabilitados y mensaje mientras se espera la red. */
    private <T> void operar(String espera, Tareas.Trabajo<T> trabajo, java.util.function.Consumer<T> alTerminar,
                            Operacion operacion) {
        ocupado = true;
        mostrarMensaje(espera, BotonAsiento.TINTA);
        actualizarControles();
        tareas.ejecutar(trabajo, resultado -> {
            ocupado = false;
            alTerminar.accept(resultado);
            pintarMapa();
            actualizarControles();
        }, error -> {
            ocupado = false;
            mostrarMensaje(Textos.error(error, operacion), ROJO);
            if (operacion != Operacion.APARTAR && error.codigo().equals("CONFLICTO")) consultarReserva();
            actualizarControles();
        });
    }

    private void mostrarComprobante() {
        if (reserva == null || !reserva.confirmada()) return;
        new DialogoComprobante(this, reserva, viajeDeLaReserva != null ? viajeDeLaReserva : buscarViaje(reserva.viajeId()))
            .setVisible(true);
    }

    private void salir() {
        if (reserva != null && reserva.retenida()) {
            int opcion = JOptionPane.showConfirmDialog(this,
                "Tienes el asiento " + reserva.asiento() + " apartado sin confirmar.\n"
                    + "Si sales, seguirá apartado hasta que venza y se recuperará al volver a abrir el cliente.\n¿Salir?",
                "Salir de RutaBus", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (opcion != JOptionPane.YES_OPTION) return;
            preferencias.put("reservaPendiente", reserva.id().toString());
        }
        tareas.cerrar();
        cliente.cerrar();
        dispose();
        System.exit(0);
    }

    // ---- Pintado (hilo de Swing) ---------------------------------------------------------------

    private void pintarMapa() {
        panelAsientos.mostrar(mapa, viaje == null ? 4 : viaje.columnas(), seleccionado, reserva);
        if (viaje != null && mapa != null) {
            detalleViaje.setText(viaje.empresa() + " · " + viaje.servicio() + " · " + SOLES.format(viaje.precio())
                + " · llega " + viaje.llegadaCorta() + " · " + mapa.disponibles() + " de " + mapa.capacidad() + " libres");
        }
    }

    private void actualizarControles() {
        boolean retenida = reserva != null && reserva.retenida();
        apartar.setText(seleccionado == null ? "Apartar asiento" : "Apartar asiento " + seleccionado);
        apartar.setEnabled(conectado && !ocupado && !retenida && seleccionado != null);
        confirmar.setEnabled(conectado && !ocupado && retenida);
        liberar.setEnabled(conectado && !ocupado && retenida);
        comprobante.setEnabled(reserva != null && reserva.confirmada());
        pasajero.setEnabled(!retenida);
        if (reserva == null) {
            resumenReserva.setText("<html>Elige un asiento libre en el mapa.</html>");
            cuentaRegresiva.setText(" ");
        } else {
            Viaje v = viajeDeLaReserva;
            String ruta = v == null ? reserva.viajeId() : v.origen() + " → " + v.destino() + " · " + v.fecha() + " " + v.salida();
            resumenReserva.setText("<html><b>Asiento " + reserva.asiento() + "</b> · " + escapar(reserva.cliente()) + "<br>"
                + escapar(ruta) + "<br>Estado: <b>" + reserva.estado().toLowerCase() + "</b>"
                + (retenida ? "<br>Tiempo para confirmar:" : "") + "</html>");
            if (!retenida) cuentaRegresiva.setText(" ");
        }
    }

    private void mostrarMensaje(String texto, Color color) {
        mensaje.setText("<html><div style='width:190px'>" + escapar(texto) + "</div></html>");
        mensaje.setForeground(color);
    }

    private Viaje buscarViaje(String id) {
        return viajes.stream().filter(v -> v.id().equals(id)).findFirst().orElse(null);
    }

    private static String escapar(String texto) {
        return texto.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ---- Tabla de viajes ------------------------------------------------------------------------

    private static final class ModeloViajes extends AbstractTableModel {
        private static final String[] COLUMNAS = {"Salida", "Ruta", "Fecha", "Empresa", "Servicio", "Precio"};
        private List<Viaje> filas = List.of();

        void mostrar(List<Viaje> nuevas) { filas = nuevas; fireTableDataChanged(); }
        Viaje viaje(int fila) { return filas.get(fila); }
        int fila(String viajeId) {
            for (int i = 0; i < filas.size(); i++) if (filas.get(i).id().equals(viajeId)) return i;
            return -1;
        }

        @Override public int getRowCount() { return filas.size(); }
        @Override public int getColumnCount() { return COLUMNAS.length; }
        @Override public String getColumnName(int c) { return COLUMNAS[c]; }
        @Override public Object getValueAt(int f, int c) {
            Viaje v = filas.get(f);
            return switch (c) {
                case 0 -> v.salida();
                case 1 -> v.origen() + " → " + v.destino();
                case 2 -> v.fecha();
                case 3 -> v.empresa();
                case 4 -> v.servicio();
                default -> SOLES.format(v.precio());
            };
        }
    }

    /** Cambia un combo sin disparar sus ActionListener (para no refiltrar a medias). */
    private static final class ActionListenerSuspendido {
        static void sin(JComboBox<?> combo, Runnable cambio) {
            var oyentes = combo.getActionListeners();
            for (var o : oyentes) combo.removeActionListener(o);
            try { cambio.run(); } finally { for (var o : oyentes) combo.addActionListener(o); }
        }
    }
}
