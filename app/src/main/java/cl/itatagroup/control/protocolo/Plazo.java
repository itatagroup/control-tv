package cl.itatagroup.control.protocolo;

/**
 * Decide cuándo dar por muerta la conexión. La tele late cada 5 s, pero solo si nadie le habla: cada orden que recibe
 * reinicia su cuenta, así que mientras se aprietan botones seguido no late nunca y ese silencio no es una caída.
 */
final class Plazo {
    /** Tres latidos perdidos. */
    static final long MUERTA_MS = 16000;
    /** Con este silencio el latido ya viene atrasado: apretar otro botón no compra más tiempo. */
    static final long ATRASADO_MS = 8000;

    private long desde;

    Plazo(long ahora) {
        desde = ahora;
    }

    synchronized void llego(long ahora) {
        desde = ahora;
    }

    synchronized void enviado(long ahora) {
        if (ahora - desde < ATRASADO_MS) desde = ahora;
    }

    synchronized boolean vencido(long ahora) {
        return ahora - desde >= MUERTA_MS;
    }
}
