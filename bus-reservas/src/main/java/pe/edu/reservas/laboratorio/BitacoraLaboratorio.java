package pe.edu.reservas.laboratorio;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import pe.edu.reservas.laboratorio.ModeloLaboratorio.Evento;

final class BitacoraLaboratorio {
    private final long inicio = System.nanoTime();
    private final AtomicLong secuencia = new AtomicLong();
    private final ConcurrentLinkedQueue<Evento> eventos = new ConcurrentLinkedQueue<>();

    void registrar(String accion, String detalle, int fase) {
        eventos.add(new Evento(secuencia.incrementAndGet(), transcurridoMs(),
                Thread.currentThread().getName(), accion, detalle, fase));
    }
    double transcurridoMs() { return redondear((System.nanoTime() - inicio) / 1_000_000.0); }
    static double redondear(double valor) { return Math.round(valor * 100.0) / 100.0; }
    List<Evento> eventos() {
        return eventos.stream().sorted(Comparator.comparingLong(Evento::orden)).toList();
    }
}
