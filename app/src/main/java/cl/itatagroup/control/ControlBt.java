package cl.itatagroup.control;

import android.annotation.TargetApi;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

/**
 * El teléfono como teclado Bluetooth de un equipo, para cuando no hay Wi-Fi. Sirve con el equipo despierto: no lo enciende.
 *
 * <p>Android quita el registro del teclado cuando la app deja de estar en primer plano o al apagar el Bluetooth, y el equipo puede
 * tardar en aparecer. Por eso no se encadenan avisos: cada cierto rato se mira qué falta (servicio, registro, emparejamiento,
 * conexión) y se da ese paso. Todo corre en el hilo de la interfaz.
 */
@TargetApi(28)
final class ControlBt {
    interface Oyente {
        void cambio(boolean conectado);
        /** Solo al emparejar: no se pudo. */
        void fallo();
    }

    private static final int TECLADO = 1, MEDIOS = 2;
    private static final int CADA_MS = 1000, RECONECTAR_MS = 5000, EMPAREJAR_MS = 60_000, SOLTAR_MS = 60;

    // Descriptor HID: informe 1, teclado de 8 bytes; informe 2, un botón de medios de 16 bits.
    private static final byte[] DESCRIPTOR = bytes(
            0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, TECLADO,
            0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
            0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
            0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00, 0xC0,
            0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, MEDIOS,
            0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03, 0x75, 0x10, 0x95, 0x01, 0x81, 0x00, 0xC0);

    private final Context contexto;
    private final BluetoothAdapter adaptador;
    private final Oyente oyente;
    private final Handler interfaz = new Handler(Looper.getMainLooper());
    private final Runnable revisar = this::revisar;

    /** Sube al cerrar: lo que llegue de una apertura anterior se ignora. */
    private int apertura;
    private BluetoothDevice equipo;
    private BluetoothHidDevice hid;
    private boolean pidiendoServicio, registrado, conectado, emparejando;
    private long ultimaConexion, limite;
    private boolean pidioEmparejar;

    ControlBt(Context c, Oyente oyente) {
        contexto = c.getApplicationContext();
        adaptador = c.getSystemService(BluetoothManager.class).getAdapter();
        this.oyente = oyente;
    }

    static boolean hay(Context c) {
        return Build.VERSION.SDK_INT >= 28 && c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)
                && c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP);
    }

    static boolean permitido(Context c) {
        return Build.VERSION.SDK_INT < 31
                || c.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    boolean encendido() {
        return adaptador != null && adaptador.isEnabled();
    }

    boolean conectado() {
        return conectado;
    }

    /** La dirección del equipo abierto, o null. */
    String equipo() {
        return equipo == null ? null : equipo.getAddress();
    }

    /** Se queda intentando hasta {@link #cerrar}. Llamarlo de nuevo con el mismo equipo no corta nada. */
    void abrir(String mac) {
        if (equipo != null && equipo.getAddress().equals(mac)) return;
        cerrar();
        if (adaptador == null || !BluetoothAdapter.checkBluetoothAddress(mac)) return;
        equipo = adaptador.getRemoteDevice(mac);
        revisar();
    }

    /** Como {@link #abrir}, y además empareja si hace falta. Avisa {@code fallo} si no resulta en un minuto. */
    void emparejar(BluetoothDevice d) {
        cerrar();
        equipo = d;
        emparejando = true;
        pidioEmparejar = false;
        limite = SystemClock.elapsedRealtime() + EMPAREJAR_MS;
        revisar();
    }

    void cerrar() {
        interfaz.removeCallbacksAndMessages(null);
        if (hid != null) { // aunque Android todavía no confirme el registro: si queda pedido, rechaza el siguiente
            try {
                if (conectado) hid.disconnect(equipo);
                hid.unregisterApp();
            } catch (RuntimeException e) { // quitaron el permiso o se apagó el Bluetooth
                Log.w("ControlTV", "Al cerrar el Bluetooth", e);
            }
        }
        soltarServicio();
        equipo = null;
        conectado = emparejando = false;
        ultimaConexion = 0;
    }

    /** Lo que avise el servicio soltado se ignora. Android no avisa siempre que apagan el Bluetooth: por eso se llama también al verlo. */
    private void soltarServicio() {
        apertura++;
        BluetoothHidDevice h = hid;
        hid = null;
        pidiendoServicio = registrado = false;
        if (h != null) adaptador.closeProfileProxy(BluetoothProfile.HID_DEVICE, h);
    }

    private void revisar() {
        interfaz.removeCallbacks(revisar);
        if (equipo == null) return;
        if (emparejando && SystemClock.elapsedRealtime() > limite) {
            fallar();
            return;
        }
        try {
            if (permitido(contexto) && encendido()) {
                avanzar();
            } else {
                soltarServicio();
                cambiar(false);
            }
        } catch (RuntimeException e) { // el permiso o el Bluetooth pueden irse entre la pregunta y el uso
            Log.w("ControlTV", "Bluetooth", e);
        }
        if (equipo != null) interfaz.postDelayed(revisar, CADA_MS);
    }

    private void avanzar() {
        if (hid == null) {
            if (!pidiendoServicio) pedirServicio();
        } else if (!registrado) {
            registrar();
        } else if (equipo.getBondState() != BluetoothDevice.BOND_BONDED) {
            // Fuera del emparejamiento no se pide solo: significa que lo olvidaron en los ajustes.
            if (emparejando && equipo.getBondState() == BluetoothDevice.BOND_NONE) {
                if (pidioEmparejar) fallar(); // lo rechazaron
                else pidioEmparejar = equipo.createBond();
            }
        } else if (!conectado && hid.getConnectionState(equipo) == BluetoothProfile.STATE_DISCONNECTED
                && SystemClock.elapsedRealtime() - ultimaConexion > RECONECTAR_MS) {
            ultimaConexion = SystemClock.elapsedRealtime();
            hid.connect(equipo);
        }
    }

    private void fallar() {
        cerrar();
        oyente.fallo();
    }

    private void pedirServicio() {
        int esta = apertura;
        pidiendoServicio = true;
        boolean ok = adaptador.getProfileProxy(contexto, new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int perfil, BluetoothProfile p) {
                if (esta != apertura) {
                    adaptador.closeProfileProxy(perfil, p);
                    return;
                }
                hid = (BluetoothHidDevice) p;
                pidiendoServicio = false;
                revisar();
            }

            @Override public void onServiceDisconnected(int perfil) {
                if (esta != apertura) return;
                soltarServicio(); // se vuelve a pedir en la próxima vuelta
                cambiar(false);
            }
        }, BluetoothProfile.HID_DEVICE);
        if (!ok) {
            pidiendoServicio = false;
            if (emparejando) fallar(); // el fabricante no trae este perfil
        }
    }

    private void registrar() {
        int esta = apertura;
        hid.registerApp(new BluetoothHidDeviceAppSdpSettings("Control TV", "Control remoto", "Itatagroup",
                BluetoothHidDevice.SUBCLASS1_COMBO, DESCRIPTOR), null, null, contexto.getMainExecutor(), new BluetoothHidDevice.Callback() {
            @Override public void onAppStatusChanged(BluetoothDevice d, boolean si) {
                if (esta != apertura) return;
                registrado = si;
                if (!si) cambiar(false);
                else revisar();
            }

            @Override public void onConnectionStateChanged(BluetoothDevice d, int estado) {
                if (esta == apertura && d.equals(equipo)) cambiar(estado == BluetoothProfile.STATE_CONNECTED);
            }

            @Override public void onGetReport(BluetoothDevice d, byte tipo, byte id, int largo) {
                if (esta == apertura && hid != null) hid.replyReport(d, tipo, id, new byte[id == MEDIOS ? 2 : 8]);
            }
        });
    }

    private void cambiar(boolean si) {
        if (conectado == si) return;
        conectado = si;
        if (si) emparejando = false;
        oyente.cambio(si);
    }

    static boolean sabe(int tecla) {
        return codigo(tecla) != 0;
    }

    /** Una pulsación corta. */
    void tecla(int tecla) {
        apretar(tecla);
        int esta = apertura;
        interfaz.postDelayed(() -> {
            if (esta == apertura) soltar(tecla);
        }, SOLTAR_MS);
    }

    void apretar(int tecla) {
        int c = codigo(tecla);
        if (c < 0) informe(MEDIOS, new byte[] {(byte) -c, (byte) (-c >> 8)});
        else informe(TECLADO, new byte[] {0, 0, (byte) c, 0, 0, 0, 0, 0});
    }

    void soltar(int tecla) {
        if (codigo(tecla) < 0) informe(MEDIOS, new byte[2]);
        else informe(TECLADO, new byte[8]);
    }

    private void informe(int id, byte[] datos) {
        if (!conectado || hid == null) return;
        try {
            hid.sendReport(equipo, id, datos);
        } catch (SecurityException e) {
            Log.w("ControlTV", "Bluetooth", e);
        }
    }

    /** Positivo: tecla de teclado. Negativo: botón de medios. Cero: no hay. */
    private static int codigo(int tecla) {
        switch (tecla) {
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 0x4F;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 0x50;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 0x51;
            case KeyEvent.KEYCODE_DPAD_UP: return 0x52;
            case KeyEvent.KEYCODE_DPAD_CENTER: return 0x28;
            case KeyEvent.KEYCODE_DEL: return 0x2A;
            case KeyEvent.KEYCODE_BACK: return -0x224;
            case KeyEvent.KEYCODE_HOME: return -0x223;
            case KeyEvent.KEYCODE_MENU: return -0x40;
            case KeyEvent.KEYCODE_VOLUME_UP: return -0xE9;
            case KeyEvent.KEYCODE_VOLUME_DOWN: return -0xEA;
            case KeyEvent.KEYCODE_VOLUME_MUTE: return -0xE2;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: return -0xCD;
            case KeyEvent.KEYCODE_MEDIA_REWIND: return -0xB4;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: return -0xB3;
            default: return 0;
        }
    }

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }
}
