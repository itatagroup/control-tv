package cl.itatagroup.control;

import android.content.Context;
import android.hardware.ConsumerIrManager;
import android.os.SystemClock;
import android.util.Log;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import cl.itatagroup.control.infrarrojo.Senal;

/** El emisor infrarrojo del teléfono. Emitir bloquea, así que va en su propio hilo. No hay forma de saber si llegó. */
final class Emisor {
    /** Silencio entre dos pulsaciones, para que la tele no las tome por una sola. */
    private static final int PAUSA_MS = 60;
    private static final int EN_COLA = 3;

    private final ConsumerIrManager ir;
    private final ExecutorService hilo = Executors.newSingleThreadExecutor();
    /** Los que se están emitiendo o esperan turno. */
    private final AtomicInteger pendientes = new AtomicInteger();
    private int vuelta;

    Emisor(Context c) {
        ir = c.getSystemService(ConsumerIrManager.class);
    }

    boolean hay() {
        return ir != null && ir.hasIrEmitter();
    }

    /**
     * Una pulsación, igual o distinta para cada aparato: salen una tras otra y cuentan como un solo envío.
     *
     * @param repetida viene de mantener apretado: si el emisor está ocupado se descarta, para que al soltar no queden envíos en
     *                 cola. Los toques sueltos sí esperan su turno.
     * @return false si había demasiado en espera y no se va a emitir
     */
    boolean pulsar(List<Senal> cuales, boolean firme, boolean repetida) {
        if (pendientes.get() >= (repetida ? 1 : EN_COLA)) return false;
        if (hilo.isShutdown()) return false; // la pantalla se cerró con el botón apretado
        int esta = vuelta++;
        pendientes.incrementAndGet();
        hilo.execute(() -> {
            for (Senal s : cuales) {
                int[] patron = s.pulsacion(esta, firme);
                try {
                    ir.transmit(s.frecuencia, patron);
                    SystemClock.sleep(PAUSA_MS);
                } catch (RuntimeException e) { // hay fabricantes que fallan con frecuencias que dicen aceptar
                    Log.w("ControlTV", "No se pudo emitir", e);
                }
            }
            pendientes.decrementAndGet();
        });
        return true;
    }

    boolean pulsar(Senal s, boolean firme, boolean repetida) {
        return pulsar(Collections.singletonList(s), firme, repetida);
    }

    void cerrar() {
        hilo.shutdown();
    }
}
