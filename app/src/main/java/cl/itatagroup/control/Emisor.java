package cl.itatagroup.control;

import android.content.Context;
import android.hardware.ConsumerIrManager;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import cl.itatagroup.control.infrarrojo.Senal;

/** El emisor infrarrojo del teléfono. Emitir bloquea, así que va en su propio hilo. No hay forma de saber si llegó. */
final class Emisor {
    private final ConsumerIrManager ir;
    private final ExecutorService hilo = Executors.newSingleThreadExecutor();
    private final AtomicBoolean ocupado = new AtomicBoolean();
    private int vuelta;

    Emisor(Context c) {
        ir = c.getSystemService(ConsumerIrManager.class);
    }

    boolean hay() {
        return ir != null && ir.hasIrEmitter();
    }

    /** Una pulsación. Si todavía se está emitiendo la anterior se descarta: al soltar el botón no quedan envíos en cola. */
    void pulsar(Senal s, boolean firme) {
        if (!ocupado.compareAndSet(false, true)) return;
        int[] patron = s.pulsacion(vuelta++, firme);
        hilo.execute(() -> {
            try {
                ir.transmit(s.frecuencia, patron);
            } catch (RuntimeException e) { // hay fabricantes que fallan con frecuencias que dicen aceptar
                Log.w("ControlTV", "No se pudo emitir", e);
            } finally {
                ocupado.set(false);
            }
        });
    }

    void cerrar() {
        hilo.shutdown();
    }
}
