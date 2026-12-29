package cl.itatagroup.control.protocolo;

/**
 * Decide cuándo dar por muerta la conexión. La tele late cada 5 s, pero solo si nadie le habla: cada orden que recibe
 * reinicia su cuenta, así que mientras se aprietan botones seguido no late nunca y ese silencio no es una caída.
 */
final class Plazo {
    /** Sin latidos ni órdenes: tres latidos perdidos. */
    static final long MUERTA_MS = 16000;
    /** Sin recibir nada aunque haya órdenes: no se sabe si la tele está, hay que comprobarlo. */
    static final long DUDA_MS = 20000;

    private long recibido, actividad;

    Plazo(long ahora) {
        llego(ahora);
    }

    synchronized void llego(long ahora) {
        recibido = actividad = ahora;
    }

    synchronized void enviado(long ahora) {
        actividad = ahora;
    }

    synchronized boolean vencido(long ahora) {
        return ahora - actividad >= MUERTA_MS;
    }

    synchronized boolean dudoso(long ahora) {
        return ahora - recibido >= DUDA_MS;
    }
}
