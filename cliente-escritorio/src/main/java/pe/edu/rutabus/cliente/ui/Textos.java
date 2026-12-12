package pe.edu.rutabus.cliente.ui;

import pe.edu.rutabus.cliente.red.ErrorServidor;

/** Mensajes claros para el usuario a partir de los codigos del protocolo. */
public final class Textos {
    public enum Operacion { APARTAR, CONFIRMAR, LIBERAR, OTRA }

    private Textos() {}

    public static String error(ErrorServidor e, Operacion operacion) {
        return switch (e.codigo()) {
            case "CONFLICTO" -> switch (operacion) {
                case APARTAR -> "Ese asiento acaba de ser apartado por otro pasajero. Elige otro asiento.";
                case CONFIRMAR, LIBERAR -> "Tu reserva ya no está vigente: venció o fue liberada.";
                case OTRA -> "La operación no se pudo completar por un conflicto con otra operación.";
            };
            case "SATURADO" -> "El servicio está saturado en este momento. Intenta nuevamente en unos segundos.";
            case "BD_NO_DISPONIBLE" -> "El servidor no puede acceder a su base de datos. Intenta nuevamente en unos segundos.";
            case ErrorServidor.INALCANZABLE -> "No hay conexión con el servidor. El cliente se está reconectando…";
            case ErrorServidor.SIN_RESPUESTA -> "El servidor no respondió a tiempo. Revisa la red e intenta de nuevo.";
            case "INVALIDO" -> "Datos no válidos: " + e.getMessage();
            case "NO_ENCONTRADO" -> "No encontrado: " + e.getMessage();
            default -> "Error del servidor (" + e.codigo() + "): " + e.getMessage();
        };
    }

    /** m:ss */
    public static String reloj(long segundos) {
        return (segundos / 60) + ":" + String.format("%02d", segundos % 60);
    }
}
