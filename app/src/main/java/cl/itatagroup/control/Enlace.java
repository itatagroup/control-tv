package cl.itatagroup.control;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.security.GeneralSecurityException;

import cl.itatagroup.control.protocolo.Conexion;
import cl.itatagroup.control.protocolo.Identidad;

/** El Wi-Fi con un equipo: lo abre, lo reintenta mientras no responda y recuerda cómo está. Todo en el hilo de la interfaz. */
final class Enlace {
    interface Oyente {
        void cambio(Enlace e);
        /** El equipo no reconoce a este teléfono. No se reintenta solo: hay que emparejar o volver a llamar a {@link #abrir()}. */
        void sinPermiso(Enlace e);
    }

    private static final int REINTENTAR_MS = 2000, RECHAZOS = 3;

    final Lugares.Aparato aparato;
    boolean conectada, encendida, rechazada;
    /** El último intento no resultó. Se sigue reintentando, sin volver a decir «Conectando». */
    boolean fallo;
    /** Lo que se muestra; null si no responde. */
    String estado;
    /** La última IP que se intentó: la descubierta puede no ser todavía la guardada. */
    String ip;

    private final Context contexto;
    private final Lugares lugares;
    private final Buscador buscador;
    private final Oyente oyente;
    private final Handler interfaz = new Handler(Looper.getMainLooper());
    private final Runnable reabrir = this::abrir;
    private Conexion conexion;
    /** Veces seguidas que colgó sin decir nada. */
    private int rechazos;

    Enlace(Context contexto, Lugares lugares, Buscador buscador, Lugares.Aparato aparato, Oyente oyente) {
        this.contexto = contexto;
        this.lugares = lugares;
        this.buscador = buscador;
        this.aparato = aparato;
        this.oyente = oyente;
    }

    void abrir() {
        cerrar();
        if (rechazada) fallo = false; // lo pidió alguien, no es un reintento
        rechazada = false;
        Lugares.Tele t = aparato.tele;
        String vista = buscador.encontradas.get(t.nombre);
        final String esta = ip = vista == null ? t.ip : vista;
        final Identidad identidad;
        try {
            identidad = lugares.identidad(); // ya existe: se creó al emparejar
        } catch (GeneralSecurityException e) {
            rechazada = true; // para que se vuelva a intentar al elegirlo
            decir(String.valueOf(e.getMessage()));
            return;
        }
        Conexion[] nueva = new Conexion[1];
        nueva[0] = conexion = new Conexion(identidad, esta, t.huella, new Conexion.Oyente() {
            private void enInterfaz(Runnable r) {
                interfaz.post(() -> {
                    if (conexion == nueva[0]) r.run();
                });
            }

            @Override public void lista() {
                enInterfaz(() -> {
                    conectada = true;
                    fallo = false;
                    rechazos = 0;
                    if (!esta.equals(t.ip)) { // la huella ya confirmó que es ella
                        t.ip = esta;
                        lugares.guardar();
                    }
                    decir(contexto.getString(R.string.conectada));
                });
            }

            @Override public void encendida(boolean si) {
                enInterfaz(() -> {
                    encendida = si;
                    decir(contexto.getString(si ? R.string.conectada : R.string.apagada));
                });
            }

            @Override public void volumen(int nivel, int maximo, boolean silencio) {
                enInterfaz(() -> {
                    if (conectada && maximo > 0) decir(contexto.getString(R.string.volumen, silencio ? 0 : nivel, maximo));
                });
            }

            @Override public void caida(Conexion.Motivo motivo, String detalle) {
                enInterfaz(() -> {
                    conectada = false;
                    fallo = true;
                    rechazos = motivo == Conexion.Motivo.COLGO ? rechazos + 1 : 0;
                    rechazada = motivo == Conexion.Motivo.SIN_PERMISO || rechazos >= RECHAZOS;
                    if (!rechazada) interfaz.postDelayed(reabrir, REINTENTAR_MS);
                    else rechazos = 0;
                    decir(rechazada ? contexto.getString(R.string.sin_permiso) : null);
                    if (rechazada) oyente.sinPermiso(Enlace.this);
                });
            }
        });
        conexion.abrir();
        if (!fallo) decir(contexto.getString(R.string.conectando));
    }

    private void decir(String texto) {
        estado = texto;
        oyente.cambio(this);
    }

    /** El router puede cambiarle la IP: se lo reconoce por nombre, y la huella confirma que es él. */
    void buscarIpNueva() {
        String vista = buscador.encontradas.get(aparato.tele.nombre);
        if (vista != null && !vista.equals(ip) && !conectada) abrir();
    }

    void cerrar() {
        interfaz.removeCallbacks(reabrir);
        conectada = false;
        if (conexion != null) conexion.cerrar(); // lo ya enviado sale antes
        conexion = null;
    }

    /** Null si no está conectado. */
    Conexion conexion() {
        return conectada ? conexion : null;
    }

    void tecla(int codigo) {
        if (conectada) conexion.tecla(codigo, Conexion.CORTA);
    }
}
