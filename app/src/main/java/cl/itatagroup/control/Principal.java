package cl.itatagroup.control;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.companion.AssociationRequest;
import android.companion.BluetoothDeviceFilter;
import android.companion.CompanionDeviceManager;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import cl.itatagroup.actualizacion.Actualizador;
import cl.itatagroup.control.infrarrojo.Mando;
import cl.itatagroup.control.infrarrojo.Senal;
import cl.itatagroup.control.protocolo.Conexion;
import cl.itatagroup.control.protocolo.Emparejador;
import cl.itatagroup.control.protocolo.Identidad;

/** La única pantalla: el control. Los botones dicen qué mandan en su {@code android:tag} del layout. */
public final class Principal extends Activity {
    private static final int REPETIR_TRAS_MS = 400, REPETIR_CADA_MS = 110, LARGA_TRAS_MS = 500, ESPERAR_WIFI_MS = 3000, TRAS_LA_TELE_MS = 1500, POR_TELE_MS = 400,
            ESPERA_MS = 250, ESPERAS = 10,
            PEDIDO_PERMISO = 1, PEDIDO_ENCENDER = 2, PEDIDO_EQUIPO = 3;
    private static final String MANIFIESTO = "https://github.com/itatagroup/control-tv/releases/latest/download/version.json";

    private final Handler interfaz = new Handler(Looper.getMainLooper());
    private Lugares lugares;
    private Emisor emisor;
    private Asistente asistente;
    /** Null si el teléfono no puede hacer de teclado Bluetooth. */
    private ControlBt bluetooth;
    /** El equipo al que se le está agregando el Bluetooth, mientras Android pregunta. */
    private Lugares.Aparato agregandoBt;
    /** Android está buscando equipos y todavía no muestra la lista. */
    private boolean buscandoBt;
    /** Cambia en cada búsqueda: los avisos de una anterior se descartan. */
    private int busquedaBt;
    private final Runnable abrirBluetooth = this::abrirBluetooth;
    /** Encender «Juntos» en cuanto conecte lo recién marcado. */
    private Runnable alConectar;
    /** Lo que falta mandarle al equipo después de encender o apagar la tele. */
    private Runnable trasLaTele;
    private Buscador buscador;
    /** El Wi-Fi con cada equipo del lugar que haga falta: el que se maneja y los de «Juntos». */
    private final Map<Lugares.Aparato, Enlace> enlaces = new LinkedHashMap<>();
    /** El que recibe las flechas, si es por Wi-Fi: su estado es el que se muestra y para él es el Bluetooth. */
    private Lugares.Aparato equipo;
    private Emparejador emparejador;
    private Actualizador actualizador;
    private AlertDialog dialogo;
    /** El aviso de una búsqueda o descarga de versión en curso; cerrarlo la cancela. */
    private AlertDialog esperaVersion;
    private Runnable alEncontrar;
    private TextView nombre, estado;
    /** Cambia al empezar o cancelar un emparejamiento: lo que llegue de uno anterior se descarta. */
    private int intento;
    private final List<View> teclas = new ArrayList<>();
    /** Lugar, elegido y nombres con que se deslizó la fila por última vez. */
    private List<Object> filaMostrada;
    /** Ya corre el plazo que se le da al Wi-Fi antes de pasar a Bluetooth. */
    private boolean esperandoWifi;
    private boolean visible, emparejando;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.principal);
        nombre = findViewById(R.id.nombre);
        estado = findViewById(R.id.estado);
        lugares = new Lugares(this);
        emisor = new Emisor(this);
        asistente = new Asistente(this, emisor);
        if (ControlBt.hay(this)) bluetooth = new ControlBt(this, oyenteBluetooth());
        buscador = new Buscador(this, this::cambiaronEncontradas);
        prepararBotones((ViewGroup) findViewById(android.R.id.content));
        findViewById(R.id.tele).setOnClickListener(v -> elegirLugar());
        findViewById(R.id.enviar).setOnClickListener(v -> enviarTexto());
        findViewById(R.id.encender).setOnClickListener(v -> encenderOApagar());
        actualizador = new Actualizador(this, "itatagroup/control-tv", "control-android", "ControlTV");
        findViewById(R.id.actualizar).setOnClickListener(v -> buscarActualizacion());
        findViewById(R.id.buscar).setOnClickListener(v -> buscarEnYoutube());
        ((EditText) findViewById(R.id.texto)).setOnEditorActionListener((v, a, e) -> {
            enviarTexto();
            return true;
        });
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        buscador.empezar();
        conectar();
        if (lugares.actual() == null && (dialogo == null || !dialogo.isShowing())) elegirLugar();
    }

    @Override protected void onStop() {
        visible = false;
        asistente.parar();
        buscador.parar();
        desconectar();
        if (agregandoBt != null && (buscandoBt || bluetooth.equipo() != null)) { // no sigue en segundo plano
            agregandoBt = null;
            buscandoBt = false;
            if (dialogo != null) dialogo.dismiss();
        }
        cerrarBluetooth();
        if (esperaVersion != null) esperaVersion.dismiss();
        super.onStop();
    }

    @Override protected void onDestroy() {
        cancelarEmparejamiento();
        if (dialogo != null) dialogo.dismiss();
        emisor.cerrar();
        super.onDestroy();
    }

    // --- conexión ---

    private void desconectar() {
        mandarPendiente();
        for (Enlace e : enlaces.values()) e.cerrar();
        enlaces.clear();
    }

    /** Apagó y salió o cambió enseguida: que el equipo no quede encendido. */
    private void mandarPendiente() {
        noEsperar();
        if (trasLaTele == null) return;
        interfaz.removeCallbacks(trasLaTele);
        trasLaTele.run();
    }

    /** Deja abiertas las conexiones que pide el lugar en uso y cierra las demás. Las que ya están no se tocan. */
    private void conectar() {
        noEsperar(); // cambió el lugar, el aparato o el reparto
        if (emparejando) return;
        Lugares.Lugar l = lugares.actual();
        List<Lugares.Aparato> quedan = visible && l != null ? l.porWifi() : new ArrayList<>();
        if (!quedan.containsAll(enlaces.keySet())) mandarPendiente();
        enlaces.values().removeIf(e -> {
            if (quedan.contains(e.aparato)) return false;
            e.cerrar();
            return true;
        });
        equipo = l != null && l.principal().tele != null ? l.principal() : null;
        for (Lugares.Aparato a : quedan) {
            Enlace e = enlaces.get(a);
            if (e == null) enlaces.put(a, e = new Enlace(this, lugares, buscador, a, oyenteWifi()));
            else if (!e.rechazada) continue;
            e.abrir();
        }
        prepararBluetooth();
        mostrarLugar(l);
    }

    private Enlace.Oyente oyenteWifi() {
        return new Enlace.Oyente() {
            @Override public void cambio(Enlace e) {
                if (e.aparato == equipo) prepararBluetooth();
                mostrarEstado();
            }

            @Override public void sinPermiso(Enlace e) {
                // Con otro cuadro abierto, o manejando otro aparato, no se interrumpe: queda el texto, y al elegirlo se vuelve a intentar.
                if (e.aparato != equipo || dialogo != null && dialogo.isShowing()) return;
                Lugares.Tele t = e.aparato.tele;
                ofrecerEmparejar(lugares.actual(), new Lugares.Tele(t.nombre, e.ip, t.huella));
            }
        };
    }

    private boolean conectada(Lugares.Aparato a) {
        return enlaces.containsKey(a) && enlaces.get(a).conectada;
    }

    // --- Bluetooth, mientras no hay Wi-Fi ---

    private boolean porBluetooth() {
        return bluetooth != null && bluetooth.conectado() && equipo != null && equipo.bt != null && equipo.bt.equals(bluetooth.equipo());
    }

    private void mostrarEstado() {
        Lugares.Lugar l = lugares.actual();
        Enlace e = enlaces.get(equipo);
        List<Lugares.Aparato> sinWifi = new ArrayList<>(); // en «Juntos» pueden faltar otros, además del que lleva las flechas
        boolean alguno = false;
        if (l != null && l.elegido() == null) for (Lugares.Aparato a : l.porWifi()) {
            alguno |= conectada(a);
            if (enlaces.containsKey(a) && enlaces.get(a).fallo && !(a == equipo && porBluetooth())) sinWifi.add(a);
        }
        if (l == null) estado.setText(R.string.sin_lugar);
        else if (e != null && e.rechazada) estado.setText(e.estado);
        else if (!sinWifi.isEmpty() && (alguno || equipo == null)) estado.setText(getString(R.string.faltan, nombres(sinWifi)));
        else if (equipo == null) estado.setText(getString(R.string.por_infrarrojo, l.principal().nombre));
        else if (e == null) estado.setText(R.string.conectando);
        else if (e.conectada) estado.setText(e.estado);
        else if (porBluetooth()) estado.setText(R.string.por_bluetooth);
        else if (e.estado != null) estado.setText(e.estado);
        else if (bluetooth != null && equipo.bt != null && !ControlBt.permitido(this)) estado.setText(R.string.sin_permiso_bt);
        else estado.setText(l.elegido() == null && l.primero(false) != null ? R.string.solo_infrarrojo : R.string.sin_conexion);
    }

    /** Con Wi-Fi sobra: hace lo mismo y más. Sin él, se le da un rato y después se pasa a Bluetooth. Si ya está abierto con ese equipo, no lo toca. */
    private void prepararBluetooth() {
        if (bluetooth == null || agregandoBt != null) return;
        String bt = equipo == null || !visible || conectada(equipo) ? null : equipo.bt;
        if (bt == null || bluetooth.equipo() != null && !bt.equals(bluetooth.equipo())) cerrarBluetooth();
        if (bt == null || bluetooth.equipo() != null || esperandoWifi) return;
        esperandoWifi = true;
        interfaz.postDelayed(abrirBluetooth, ESPERAR_WIFI_MS);
    }

    private void abrirBluetooth() {
        esperandoWifi = false;
        if (visible && agregandoBt == null && equipo != null && equipo.bt != null && !conectada(equipo)) bluetooth.abrir(equipo.bt);
    }

    private void cerrarBluetooth() {
        esperandoWifi = false;
        interfaz.removeCallbacks(abrirBluetooth);
        if (bluetooth != null) bluetooth.cerrar();
    }

    private ControlBt.Oyente oyenteBluetooth() {
        return new ControlBt.Oyente() {
            @Override public void cambio(boolean si) {
                Lugares.Aparato a = agregandoBt;
                if (si && a != null) {
                    agregandoBt = null;
                    a.bt = bluetooth.equipo();
                    lugares.guardar();
                    prepararBluetooth();
                    avisar(getString(R.string.bluetooth_listo, a.nombre));
                }
                mostrarEstado();
            }

            @Override public void fallo() {
                agregandoBt = null;
                avisar(getString(R.string.bluetooth_fallo));
                prepararBluetooth();
                mostrarEstado();
            }
        };
    }

    /** Permiso, Bluetooth encendido y elegir el equipo: cada paso lo pregunta Android y vuelve por acá. */
    private void agregarBluetooth(Lugares.Aparato a) {
        agregandoBt = a;
        if (!ControlBt.permitido(this)) {
            requestPermissions(new String[] {Manifest.permission.BLUETOOTH_CONNECT}, PEDIDO_PERMISO);
        } else if (!bluetooth.encendido()) {
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), PEDIDO_ENCENDER);
        } else {
            elegirBluetooth();
        }
    }

    /** El buscador de Android no exige permiso de ubicación ni de búsqueda: la app solo ve el equipo elegido. */
    private void elegirBluetooth() {
        mostrar(new AlertDialog.Builder(this).setMessage(R.string.buscando_bt).setCancelable(false)
                .setNegativeButton(R.string.cancelar, (d, i) -> {
                    agregandoBt = null;
                    buscandoBt = false;
                }));
        int esta = ++busquedaBt;
        buscandoBt = true;
        AssociationRequest pedido = new AssociationRequest.Builder().addDeviceFilter(new BluetoothDeviceFilter.Builder().build()).build();
        getSystemService(CompanionDeviceManager.class).associate(pedido, new CompanionDeviceManager.Callback() {
            @Override public void onDeviceFound(IntentSender cuadro) {
                if (esta != busquedaBt || !buscandoBt) return;
                buscandoBt = false;
                if (dialogo != null) dialogo.dismiss();
                try {
                    startIntentSenderForResult(cuadro, PEDIDO_EQUIPO, null, 0, 0, 0);
                } catch (IntentSender.SendIntentException e) {
                    noSeAgrego(R.string.bluetooth_fallo);
                }
            }

            @Override public void onFailure(CharSequence motivo) {
                // Con la lista ya abierta, cancelar también llega acá.
                if (esta == busquedaBt && buscandoBt) noSeAgrego(R.string.bluetooth_fallo);
            }
        }, interfaz);
    }

    private void noSeAgrego(int porque) {
        agregandoBt = null;
        buscandoBt = false;
        avisar(getString(porque));
    }

    @Override public void onRequestPermissionsResult(int pedido, String[] permisos, int[] r) {
        if (pedido != PEDIDO_PERMISO || agregandoBt == null) return;
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) agregarBluetooth(agregandoBt);
        else noSeAgrego(R.string.bluetooth_sin_permiso);
    }

    @Override protected void onActivityResult(int pedido, int resultado, Intent datos) {
        super.onActivityResult(pedido, resultado, datos);
        if (agregandoBt == null) { // Android rehízo la pantalla con la lista abierta: ya no se sabe para cuál era
            if (pedido == PEDIDO_EQUIPO && resultado == RESULT_OK) avisar(getString(R.string.bluetooth_fallo));
            return;
        }
        if (pedido == PEDIDO_ENCENDER) {
            if (resultado == RESULT_OK) agregarBluetooth(agregandoBt);
            else noSeAgrego(R.string.bluetooth_apagado);
        } else if (pedido == PEDIDO_EQUIPO) {
            BluetoothDevice d = resultado == RESULT_OK && datos != null ? datos.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE) : null;
            if (d == null) {
                agregandoBt = null;
                return;
            }
            // Lo elegido no necesita quedar asociado a la app: basta con que esté emparejado.
            getSystemService(CompanionDeviceManager.class).disassociate(d.getAddress());
            mostrar(new AlertDialog.Builder(this).setTitle(R.string.bluetooth_emparejando).setMessage(R.string.bluetooth_aceptar)
                    .setCancelable(false).setNegativeButton(R.string.cancelar, (x, i) -> {
                        agregandoBt = null;
                        cerrarBluetooth();
                    }));
            bluetooth.emparejar(d);
        }
    }

    /** Los botones y textos que corresponden a lo que hay en el lugar. */
    private void mostrarLugar(Lugares.Lugar l) {
        nombre.setText(l == null ? getString(R.string.app_name) : l.nombre);
        mostrarEstado();
        acomodar(l);
    }

    /** Qué botones se ven y cuáles sirven, según lo que hay en el lugar y a quién le hablan. */
    private void acomodar(Lugares.Lugar l) {
        mostrarSelector(l);
        // Abrir apps y escribir solo se puede por Wi-Fi; en su sitio van los canales.
        boolean soloInfrarrojo = l != null && equipo == null;
        findViewById(R.id.fila_apps).setVisibility(soloInfrarrojo ? View.GONE : View.VISIBLE);
        findViewById(R.id.fila_texto).setVisibility(soloInfrarrojo ? View.GONE : View.VISIBLE);
        findViewById(R.id.fila_canales).setVisibility(soloInfrarrojo ? View.VISIBLE : View.GONE);
        findViewById(R.id.entrada).setVisibility(destinos(KeyEvent.KEYCODE_TV_INPUT).isEmpty() ? View.GONE : View.VISIBLE);
        for (View v : teclas) v.setAlpha(l == null || algunoTiene(destinos(tecla(v)), tecla(v)) ? 1 : 0.35f);
    }

    /** Un botón por aparato, y «Juntos» si se puede. Con uno solo no hay qué elegir. */
    private void mostrarSelector(Lugares.Lugar l) {
        View marco = findViewById(R.id.selector);
        marco.setVisibility(l != null && l.aparatos.size() > 1 ? View.VISIBLE : View.GONE);
        if (marco.getVisibility() == View.GONE) return;
        List<Lugares.Aparato> opciones = new ArrayList<>(l.aparatos);
        if (l.puedeJuntos()) opciones.add(0, null);
        ViewGroup fila = findViewById(R.id.opciones);
        // Se reusan: rehacerlos perdería el desplazamiento y el foco del lector de pantalla.
        while (fila.getChildCount() > opciones.size()) fila.removeViewAt(fila.getChildCount() - 1);
        while (fila.getChildCount() < opciones.size()) getLayoutInflater().inflate(R.layout.opcion, fila);
        View elegido = null;
        for (int i = 0; i < opciones.size(); i++) {
            Lugares.Aparato a = opciones.get(i);
            Button boton = (Button) fila.getChildAt(i);
            String texto = a == null ? getString(R.string.juntos) : a.nombre;
            if (!texto.contentEquals(boton.getText())) boton.setText(texto);
            boton.setContentDescription(a == null ? getString(R.string.juntos_detalle, nombres(l.juntos()))
                    : getString(R.string.manejar_solo, a.nombre));
            boton.setSelected(a == l.elegido());
            boton.setOnClickListener(v -> elegirAparato(l, a));
            if (boton.isSelected()) elegido = boton;
        }
        // Solo si algo cambió: esto se repite en cada reintento del Wi-Fi, y quien está deslizando la fila la perdería bajo el dedo.
        List<Object> ahora = new ArrayList<>(l.nombres(null));
        ahora.add(l);
        ahora.add(l.elegido());
        if (ahora.equals(filaMostrada)) return;
        filaMostrada = ahora;
        View este = elegido;
        marco.post(() -> mostrarOpcion(marco, este));
    }

    /** Desliza la fila lo justo para que se vea entera esa opción y asome la que sigue. */
    private static void mostrarOpcion(View marco, View boton) {
        int asoma = (int) (40 * marco.getResources().getDisplayMetrics().density);
        int x = Math.max(marco.getScrollX(), boton.getRight() + asoma - marco.getWidth());
        ((HorizontalScrollView) marco).smoothScrollTo(Math.min(x, boton.getLeft() - asoma), 0);
    }

    /** @param a null para «Juntos» */
    private void elegirAparato(Lugares.Lugar l, Lugares.Aparato a) {
        l.elegir(a);
        lugares.guardar();
        conectar();
    }

    private void cambiaronEncontradas() {
        for (Enlace e : enlaces.values()) e.buscarIpNueva();
        if (alEncontrar != null) alEncontrar.run();
    }

    // --- botones ---

    private void prepararBotones(ViewGroup grupo) {
        for (int i = 0; i < grupo.getChildCount(); i++) {
            View v = grupo.getChildAt(i);
            String tag = v.getTag() instanceof String ? (String) v.getTag() : "";
            if (tag.startsWith("tecla:")) {
                teclas.add(v);
                prepararTecla(v, tecla(v));
            }
            else if (tag.startsWith("app:")) {
                v.setOnClickListener(x -> {
                    if (hayConexion(equipo)) enlaces.get(equipo).conexion().abrirEnlace(tag.substring(4));
                });
            } else if (v instanceof ViewGroup) prepararBotones((ViewGroup) v);
        }
    }

    private static int tecla(View v) {
        return Integer.parseInt(((String) v.getTag()).substring(6));
    }

    /** Cambiar de entrada o de canal no existe en un equipo por Wi-Fi: es de la tele. */
    private static boolean soloDeTele(int codigo) {
        return codigo == KeyEvent.KEYCODE_TV_INPUT || codigo == KeyEvent.KEYCODE_CHANNEL_UP || codigo == KeyEvent.KEYCODE_CHANNEL_DOWN;
    }

    private static boolean esVolumen(int codigo) {
        return codigo == KeyEvent.KEYCODE_VOLUME_UP || codigo == KeyEvent.KEYCODE_VOLUME_DOWN || codigo == KeyEvent.KEYCODE_VOLUME_MUTE;
    }

    /** A quiénes les toca esa tecla ahora, aunque no la tengan o no se pueda llegar a ellos. */
    private List<Lugares.Aparato> destinos(int codigo) {
        Lugares.Lugar l = lugares.actual();
        List<Lugares.Aparato> r = new ArrayList<>();
        if (l == null) return r;
        Lugares.Aparato a = l.elegido();
        if (a == null && esVolumen(codigo)) return l.volumen();
        if (a == null) a = soloDeTele(codigo) ? l.tele() : l.flechas();
        if (a != null && !(soloDeTele(codigo) && a.tele != null)) r.add(a);
        return r;
    }

    private static boolean algunoTiene(List<Lugares.Aparato> cuales, int codigo) {
        for (Lugares.Aparato a : cuales) if (a.tele != null || a.mando.senal(codigo) != null) return true;
        return false;
    }

    /** Dos teles con los mismos códigos reciben las dos la misma señal: mandarla dos veces las encendería y apagaría. */
    private static void sumar(List<Senal> senales, Senal s) {
        for (Senal otra : senales) if (otra.toString().equals(s.toString())) return;
        senales.add(s);
    }

    private boolean llega(Lugares.Aparato a, int codigo) {
        if (a.mando != null) return a.mando.senal(codigo) != null;
        return conectada(a) || a == equipo && porBluetooth() && ControlBt.sabe(codigo);
    }

    /**
     * @param repetida viene de mantener apretado
     * @param avisar   decir por qué si no se puede
     * @return false si no le llegó a nadie
     */
    private boolean enviar(int codigo, boolean repetida, boolean avisar) {
        List<Lugares.Aparato> cuales = destinos(codigo);
        List<Senal> senales = new ArrayList<>();
        boolean llego = false;
        for (Lugares.Aparato a : cuales) {
            if (!llega(a, codigo)) continue;
            llego = true;
            if (a.mando != null) sumar(senales, a.mando.senal(codigo));
            else if (conectada(a)) enlaces.get(a).tecla(codigo);
            else bluetooth.tecla(codigo);
        }
        if (!senales.isEmpty()) emisor.pulsar(senales, false, repetida);
        if (llego || !avisar) return llego;
        for (Lugares.Aparato a : cuales) {
            if (a.tele == null) continue;
            hayConexion(a); // dice por qué no
            return false;
        }
        avisarCorto(cuales.isEmpty() ? R.string.sin_lugar : R.string.sin_boton);
        return false;
    }

    private void prepararTecla(View v, int codigo) {
        // El clic lo usa el lector de pantalla; el dedo pasa por el toque, que distingue mantener apretado.
        v.setOnClickListener(x -> corta(codigo));
        boolean repite = codigo >= KeyEvent.KEYCODE_DPAD_UP && codigo <= KeyEvent.KEYCODE_DPAD_RIGHT
                || codigo == KeyEvent.KEYCODE_VOLUME_UP || codigo == KeyEvent.KEYCODE_VOLUME_DOWN
                || codigo == KeyEvent.KEYCODE_DEL;
        v.setOnTouchListener(new View.OnTouchListener() {
            private Conexion larga;
            private boolean largaBt;
            private final Runnable alMantener = new Runnable() {
                @Override public void run() {
                    if (repite) {
                        if (enviar(codigo, true, false)) interfaz.postDelayed(this, REPETIR_CADA_MS);
                        return;
                    }
                    List<Lugares.Aparato> cuales = destinos(codigo);
                    Lugares.Aparato a = cuales.size() == 1 ? cuales.get(0) : null;
                    if (a != null && a.tele != null && llega(a, codigo)) { // por infrarrojo no hay «mantener»: se manda al soltar
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        largaBt = !conectada(a);
                        if (largaBt) {
                            bluetooth.apretar(codigo);
                            return;
                        }
                        larga = enlaces.get(a).conexion();
                        larga.tecla(codigo, Conexion.INICIO_LARGA);
                    }
                }
            };

            @Override public boolean onTouch(View x, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        v.setPressed(true);
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        if (repite) corta(codigo);
                        interfaz.postDelayed(alMantener, repite ? REPETIR_TRAS_MS : LARGA_TRAS_MS);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.setPressed(false);
                        interfaz.removeCallbacks(alMantener);
                        if (larga != null) {
                            larga.tecla(codigo, Conexion.FIN_LARGA);
                            larga = null;
                        } else if (largaBt) {
                            bluetooth.soltar(codigo);
                            largaBt = false;
                        } else if (!repite && e.getActionMasked() == MotionEvent.ACTION_UP
                                && e.getX() >= 0 && e.getY() >= 0 && e.getX() < v.getWidth() && e.getY() < v.getHeight()) {
                            corta(codigo);
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });
    }

    private void corta(int codigo) {
        enviar(codigo, false, true);
    }

    private void avisarCorto(int texto) {
        avisarCorto(getString(texto));
    }

    private void avisarCorto(String texto) {
        Toast.makeText(this, texto, Toast.LENGTH_SHORT).show();
    }

    /** Si no hay, dice por qué. */
    private boolean hayConexion(Lugares.Aparato a) {
        if (a == null) avisarCorto(R.string.sin_lugar);
        else if (conectada(a)) return true;
        else if (a == equipo && porBluetooth()) avisarCorto(R.string.pide_wifi);
        else avisarCorto(getString(R.string.sin_conectar, a.nombre));
        return false;
    }

    private void noEsperar() {
        if (alConectar != null) interfaz.removeCallbacks(alConectar);
        alConectar = null;
    }

    private void encenderOApagar() {
        noEsperar();
        Lugares.Lugar l = lugares.actual();
        if (l == null) {
            avisarCorto(R.string.sin_lugar);
            return;
        }
        Lugares.Aparato a = l.elegido();
        if (a == null) {
            if (l.preguntado || losQueSeApagan(l.aparatos).isEmpty()) encenderOApagarJuntos(losQueSeApagan(l.encendido()));
            else elegirEncendido(l, R.string.encendido_detalle, () -> encenderAlConectar(l, ESPERAS));
        } else if (a.tele != null) encenderOApagarEquipos(Collections.singletonList(a));
        else if (a.mando.senal(Mando.ENCENDER) == null) avisarCorto(R.string.sin_boton);
        else emisor.pulsar(a.mando.senal(Mando.ENCENDER), true, false);
    }

    /** Lo recién marcado puede estar conectándose todavía: se le da un rato para que no se quede sin la orden. */
    private void encenderAlConectar(Lugares.Lugar l, int faltan) {
        noEsperar();
        for (Lugares.Aparato a : l.encendido()) {
            if (faltan == 0 || a.tele == null || conectada(a) || a == equipo && porBluetooth()) continue;
            if (faltan == ESPERAS) avisarCorto(R.string.conectando);
            alConectar = () -> encenderAlConectar(l, faltan - 1);
            interfaz.postDelayed(alConectar, ESPERA_MS);
            return;
        }
        encenderOApagar();
    }

    private static List<Lugares.Aparato> losQueSeApagan(List<Lugares.Aparato> cuales) {
        List<Lugares.Aparato> r = new ArrayList<>();
        for (Lugares.Aparato a : cuales) if (a.tele != null || a.mando.senal(Mando.ENCENDER) != null) r.add(a);
        return r;
    }

    /**
     * El infrarrojo va primero: si un equipo se durmiera antes, algunos apagan la tele por HDMI y el infrarrojo la encendería de
     * nuevo. A los equipos se les manda dormir o despertar, que no alternan, porque la tele también puede haberlo hecho por HDMI.
     */
    private void encenderOApagarJuntos(List<Lugares.Aparato> cuales) {
        List<Senal> senales = new ArrayList<>();
        List<Lugares.Aparato> equipos = new ArrayList<>();
        for (Lugares.Aparato a : cuales) {
            if (a.tele != null) equipos.add(a);
            else sumar(senales, a.mando.senal(Mando.ENCENDER));
        }
        if (senales.isEmpty()) {
            if (equipos.isEmpty()) avisarCorto(R.string.sin_boton);
            else encenderOApagarEquipos(equipos);
            return;
        }
        if (!emisor.pulsar(senales, true, false) || equipos.isEmpty()) return;
        if (trasLaTele != null) { // dos toques seguidos: la tele quedó como estaba, y los equipos también
            interfaz.removeCallbacks(trasLaTele);
            trasLaTele = null;
            return;
        }
        // Sin Wi-Fi suelen estar dormidos y los despierta la tele. Por Bluetooth está despierto, y así no se lo puede dormir.
        if (equipos.contains(equipo) && !conectada(equipo) && porBluetooth()) avisarCorto(getString(R.string.equipo_sigue, equipo.nombre));
        List<Enlace> conWifi = conectados(equipos);
        if (conWifi.isEmpty()) return;
        int tecla = algunoEncendido(conWifi) ? KeyEvent.KEYCODE_SLEEP : KeyEvent.KEYCODE_WAKEUP;
        trasLaTele = () -> {
            trasLaTele = null;
            for (Enlace e : conWifi) e.tecla(tecla);
        };
        interfaz.postDelayed(trasLaTele, TRAS_LA_TELE_MS + POR_TELE_MS * (senales.size() - 1));
    }

    private List<Enlace> conectados(List<Lugares.Aparato> cuales) {
        List<Enlace> r = new ArrayList<>();
        for (Lugares.Aparato a : cuales) if (conectada(a)) r.add(enlaces.get(a));
        return r;
    }

    private static boolean algunoEncendido(List<Enlace> cuales) {
        for (Enlace e : cuales) if (e.encendida) return true;
        return false;
    }

    /** Solo por Wi-Fi. Apagar se confirma: hay equipos que cortan el Wi-Fi al dormirse y después no hay cómo despertarlos. */
    private void encenderOApagarEquipos(List<Lugares.Aparato> cuales) {
        List<Enlace> conWifi = conectados(cuales);
        if (conWifi.isEmpty()) {
            hayConexion(cuales.get(0));
            return;
        }
        boolean uno = cuales.size() == 1;
        if (!algunoEncendido(conWifi)) {
            for (Enlace e : conWifi) e.tecla(uno ? KeyEvent.KEYCODE_POWER : KeyEvent.KEYCODE_WAKEUP);
            return;
        }
        List<Lugares.Aparato> seApagan = new ArrayList<>();
        for (Enlace e : conWifi) seApagan.add(e.aparato);
        mostrar(new AlertDialog.Builder(this).setTitle(getString(R.string.apagar_titulo, nombres(seApagan)))
                .setMessage(lugares.actual().tele() == null ? R.string.apagar_detalle : R.string.apagar_detalle_con_tele)
                .setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.apagar, (d, i) -> {
                    List<Enlace> ahora = conectados(cuales); // con el cuadro abierto pudo cortarse o abrirse de nuevo
                    if (ahora.isEmpty()) hayConexion(cuales.get(0));
                    for (Enlace e : ahora) e.tecla(uno ? KeyEvent.KEYCODE_POWER : KeyEvent.KEYCODE_SLEEP);
                }));
    }

    private static String nombres(List<Lugares.Aparato> cuales) {
        List<String> r = new ArrayList<>();
        for (Lugares.Aparato a : cuales) r.add(a.nombre);
        return String.join(", ", r);
    }

    private void enviarTexto() {
        EditText campo = findViewById(R.id.texto);
        if (campo.length() == 0 || !hayConexion(equipo)) return;
        enlaces.get(equipo).conexion().texto(campo.getText().toString());
        campo.setText("");
    }

    /** YouTube trae su propio teclado en pantalla, que no recibe texto de afuera: se le abre la búsqueda hecha. */
    private void buscarEnYoutube() {
        EditText campo = findViewById(R.id.texto);
        if (campo.length() == 0) {
            avisarCorto(R.string.escriba_antes);
            campo.requestFocus();
            return;
        }
        if (!hayConexion(equipo)) return;
        enlaces.get(equipo).conexion().abrirEnlace("https://www.youtube.com/results?search_query=" + Uri.encode(campo.getText().toString()));
        campo.setText("");
    }

    /** Los botones de volumen del teléfono mueven el de la tele. */
    @Override public boolean onKeyDown(int codigo, KeyEvent e) {
        if (codigo == KeyEvent.KEYCODE_VOLUME_UP || codigo == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (enviar(codigo, e.getRepeatCount() > 0, false)) return true; // si no le llega a nadie, mueve el del teléfono
        }
        return super.onKeyDown(codigo, e);
    }

    // --- lugares ---

    /** Los lugares guardados y los equipos nuevos que se vean en la red. */
    private void elegirLugar() {
        AlertDialog.Builder b = new AlertDialog.Builder(this).setPositiveButton(R.string.agregar, (d, i) -> agregar());
        Lugares.Lugar actual = lugares.actual();
        if (actual != null) b.setNeutralButton(R.string.editar_lugar, (d, i) -> editar(actual));
        elegir(b, R.string.elegir_lugar, null, true);
    }

    /** Quien empareja un equipo suele tener la tele al frente: es el momento de mostrar que también se puede manejar. */
    private void ofrecerTele(Lugares.Lugar l, Lugares.Aparato a) {
        if (!emisor.hay() || l.primero(false) != null) return;
        mostrar(new AlertDialog.Builder(this).setMessage(getString(R.string.ofrecer_tele, a.nombre))
                .setNegativeButton(R.string.ahora_no, null).setPositiveButton(R.string.sumar_tele, (d, i) -> ponerInfrarrojo(l, null, false)));
    }

    /** Todo lo que se puede sumar: primero al lugar en uso, después otro lugar. */
    private void agregar() {
        List<String> textos = new ArrayList<>();
        List<Runnable> acciones = new ArrayList<>();
        Lugares.Lugar l = lugares.actual();
        if (l != null && emisor.hay()) {
            textos.add(getString(R.string.sumar_infrarrojo, l.nombre));
            acciones.add(() -> ponerInfrarrojo(l, null, false));
        }
        if (l != null) {
            textos.add(getString(R.string.sumar_wifi, l.nombre));
            acciones.add(() -> elegirEquipo(l));
        }
        if (l != null && emisor.hay()) {
            textos.add(getString(R.string.sumar_barra, l.nombre));
            acciones.add(() -> ponerInfrarrojo(l, null, true));
        }
        if (l != null && equipo != null && equipo.bt == null && bluetooth != null) {
            Lugares.Aparato a = equipo;
            textos.add(getString(R.string.sumar_bluetooth, a.nombre));
            acciones.add(() -> ofrecerBluetooth(a));
        }
        textos.add(getString(l == null ? R.string.agregar_wifi : R.string.otro_wifi));
        acciones.add(() -> elegirEquipo(null));
        if (emisor.hay()) {
            textos.add(getString(l == null ? R.string.agregar_infrarrojo : R.string.otro_infrarrojo));
            acciones.add(() -> ponerInfrarrojo(null, null, false));
        }
        if (acciones.size() == 1) {
            acciones.get(0).run();
            return;
        }
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.agregar)
                .setItems(textos.toArray(new String[0]), (d, i) -> acciones.get(i).run()).setNegativeButton(R.string.cancelar, null));
    }

    private void ofrecerBluetooth(Lugares.Aparato a) {
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.bluetooth_titulo).setMessage(R.string.bluetooth_detalle)
                .setNegativeButton(R.string.cancelar, null).setPositiveButton(R.string.seguir, (d, i) -> agregarBluetooth(a)));
    }

    /** @param destino el lugar que recibe el equipo, o null para uno nuevo */
    private void elegirEquipo(Lugares.Lugar destino) {
        elegir(new AlertDialog.Builder(this).setPositiveButton(R.string.otra_ip, (d, i) -> pedirIp(destino))
                .setNegativeButton(R.string.cancelar, null), R.string.elegir_equipo, destino, false);
    }

    /** Una lista que crece a medida que aparecen equipos en la red. Con {@code conLugares} empieza por los guardados. */
    private void elegir(AlertDialog.Builder b, int titulo, Lugares.Lugar destino, boolean conLugares) {
        List<Runnable> acciones = new ArrayList<>();
        ArrayAdapter<String> textos = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        AlertDialog este = mostrar(b.setTitle(titulo).setAdapter(textos, (d, i) -> acciones.get(i).run()));
        if (este == null) return;
        alEncontrar = () -> {
            acciones.clear();
            textos.clear();
            for (Lugares.Lugar l : lugares.lista) {
                if (conLugares) {
                    textos.add(l.nombre + "\n" + describir(l));
                    acciones.add(() -> usar(l));
                } else if (destino != null && l != destino) { // ya emparejados: se pueden mover
                    for (Lugares.Aparato a : l.aparatos) {
                        if (a.tele == null) continue;
                        textos.add(a.nombre + "\n" + getString(R.string.mover_desde, l.nombre));
                        acciones.add(() -> mover(a, l, destino));
                    }
                }
            }
            for (Map.Entry<String, String> e : buscador.encontradas.entrySet()) {
                boolean conocido = false;
                for (Lugares.Lugar l : lugares.lista) {
                    for (Lugares.Aparato a : l.aparatos) {
                        conocido |= a.tele != null && (a.tele.nombre.equals(e.getKey()) || a.tele.ip.equals(e.getValue()));
                    }
                }
                if (conocido) continue;
                textos.add(e.getKey() + "\n" + (conLugares ? getString(R.string.nuevo, e.getValue()) : e.getValue()));
                acciones.add(() -> emparejar(destino, new Lugares.Tele(e.getKey(), e.getValue(), null)));
            }
            este.setTitle(acciones.isEmpty() ? R.string.buscando : titulo);
        };
        alEncontrar.run();
        este.setOnDismissListener(d -> {
            if (dialogo == este) alEncontrar = null;
        });
    }

    private String describir(Lugares.Lugar l) {
        Lugares.Aparato a = l.aparatos.get(0);
        if (l.aparatos.size() > 1) return String.join(" · ", l.nombres(null));
        return a.tele == null ? getString(R.string.por_infrarrojo, a.nombre) : getString(R.string.solo_wifi, a.tele.ip);
    }

    private void usar(Lugares.Lugar l) {
        lugares.usar(l);
        conectar();
    }

    private void mover(Lugares.Aparato a, Lugares.Lugar desde, Lugares.Lugar hacia) {
        lugares.mover(a, desde, hacia);
        conectar();
    }

    /**
     * @param destino null para un lugar nuevo
     * @param cual    el aparato al que se le cambian los códigos, o null si es otro
     */
    private void ponerInfrarrojo(Lugares.Lugar destino, Lugares.Aparato cual, boolean barra) {
        asistente.empezar(barra, (marca, mando) -> {
            Lugares.Lugar l = destino == null ? new Lugares.Lugar(Lugares.libre(marca, nombresDeLugares())) : destino;
            Lugares.Aparato a = cual == null ? new Lugares.Aparato() : cual;
            if (cual == null || a.nombre.matches(Pattern.quote(nombreInicial(a.marca, barra)) + "( \\d+)?")) a.nombre = Lugares.libre(nombreInicial(marca, barra), l.nombres(cual)); // el puesto a mano se respeta
            a.marca = marca;
            a.mando = mando;
            a.barra = barra;
            if (cual == null) l.agregar(a);
            usar(l);
            Senal encender = mando.senal(Mando.ENCENDER);
            AlertDialog.Builder b = new AlertDialog.Builder(this).setPositiveButton(R.string.seguir, null)
                    .setMessage(getString(encender == null ? R.string.infrarrojo_listo_sin_encendido : R.string.infrarrojo_listo, a.nombre));
            if (cual != null) b.setMessage(getString(R.string.codigos_cambiados, a.nombre));
            if (encender != null) b.setNeutralButton(R.string.encender_ahora, (d, i) -> emisor.pulsar(encender, true, false));
            mostrar(b);
        });
    }

    private String nombreInicial(String marca, boolean barra) {
        return barra ? getString(R.string.barra_de, marca) : marca;
    }

    private List<String> nombresDeLugares() {
        List<String> r = new ArrayList<>();
        for (Lugares.Lugar l : lugares.lista) r.add(l.nombre);
        return r;
    }

    private void editar(Lugares.Lugar l) {
        List<String> textos = new ArrayList<>();
        List<Runnable> acciones = new ArrayList<>();
        textos.add(getString(R.string.cambiar_nombre_lugar));
        acciones.add(() -> cambiarNombre(R.string.cambiar_nombre_lugar, l.nombre, new ArrayList<>(), n -> l.nombre = n));
        for (Lugares.Aparato a : l.aparatos) {
            textos.add(getString(a.tele == null ? R.string.editar_infrarrojo : R.string.editar_wifi, a.nombre));
            acciones.add(() -> editarAparato(l, a));
        }
        if (l.puedeJuntos()) {
            textos.add(getString(R.string.reparto));
            acciones.add(() -> editarJuntos(l));
        }
        textos.add(getString(R.string.borrar_lugar));
        acciones.add(() -> mostrar(new AlertDialog.Builder(this).setTitle(getString(R.string.borrar_titulo, l.nombre))
                .setMessage(R.string.borrar_detalle).setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.borrar_lugar, (d, i) -> {
                    lugares.borrar(l);
                    conectar();
                    if (lugares.actual() == null) elegirLugar();
                })));
        mostrar(new AlertDialog.Builder(this).setTitle(l.nombre)
                .setItems(textos.toArray(new String[0]), (d, i) -> acciones.get(i).run()).setNegativeButton(R.string.cancelar, null));
    }

    /** Cada elección vuelve acá, para ver cómo quedó el conjunto. */
    private void editarJuntos(Lugares.Lugar l) {
        List<String> textos = new ArrayList<>();
        List<Runnable> acciones = new ArrayList<>();
        textos.add(getString(R.string.reparto_flechas, l.flechas().nombre));
        acciones.add(() -> mostrar(new AlertDialog.Builder(this).setTitle(R.string.flechas_titulo)
                .setSingleChoiceItems(l.nombres(null).toArray(new String[0]), l.aparatos.indexOf(l.flechas()), (d, i) -> {
                    l.flechas(l.aparatos.get(i));
                    seRepartio(l);
                }).setNegativeButton(R.string.cancelar, (d, i) -> editarJuntos(l))));
        textos.add(getString(R.string.reparto_volumen, nombres(l.volumen())));
        acciones.add(() -> elegirVarios(R.string.volumen_titulo, 0, l.aparatos, l.volumen(), cuales -> {
            l.volumen(cuales);
            seRepartio(l);
        }));
        List<Lugares.Aparato> conEncendido = losQueSeApagan(l.encendido());
        if (!losQueSeApagan(l.aparatos).isEmpty()) {
            textos.add(getString(R.string.reparto_encendido, l.preguntado ? nombres(conEncendido) : getString(R.string.preguntar)));
            acciones.add(() -> elegirEncendido(l, 0, () -> seRepartio(l)));
        }
        if (l.primero(true) != null && l.tele() != null) {
            textos.add(getString(R.string.encender_juntos));
            acciones.add(() -> avisar(getString(R.string.encender_juntos_detalle)));
        }
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.reparto)
                .setItems(textos.toArray(new String[0]), (d, i) -> acciones.get(i).run()).setPositiveButton(R.string.listo, null));
    }

    private void seRepartio(Lugares.Lugar l) {
        lugares.guardar();
        conectar();
        editarJuntos(l);
    }

    private void elegirEncendido(Lugares.Lugar l, int detalle, Runnable despues) {
        elegirVarios(R.string.encendido_titulo, detalle, losQueSeApagan(l.aparatos), l.encendido(), cuales -> {
            l.encendido(cuales);
            lugares.guardar();
            conectar(); // puede hacer falta uno que no estaba conectado
            despues.run();
        });
    }

    /** @param detalle 0 si no lleva */
    private void elegirVarios(int titulo, int detalle, List<Lugares.Aparato> opciones, List<Lugares.Aparato> marcados, Consumer<List<Lugares.Aparato>> alElegir) {
        LinearLayout caja = new LinearLayout(this);
        caja.setOrientation(LinearLayout.VERTICAL);
        if (detalle != 0) {
            TextView texto = new TextView(this);
            texto.setTextSize(16);
            texto.setText(getString(detalle) + "\n");
            caja.addView(texto);
        }
        List<CheckBox> casillas = new ArrayList<>();
        for (Lugares.Aparato a : opciones) {
            CheckBox c = new CheckBox(this);
            c.setText(a.nombre);
            c.setTextSize(16);
            c.setMinHeight((int) (48 * getResources().getDisplayMetrics().density));
            c.setChecked(marcados.contains(a));
            casillas.add(c);
            caja.addView(c);
        }
        ScrollView rollo = new ScrollView(this);
        rollo.addView(conMargen(caja));
        AlertDialog este = mostrar(new AlertDialog.Builder(this).setTitle(titulo).setView(rollo).setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.guardar, (d, i) -> {
                    List<Lugares.Aparato> cuales = new ArrayList<>();
                    for (int k = 0; k < casillas.size(); k++) if (casillas.get(k).isChecked()) cuales.add(opciones.get(k));
                    alElegir.accept(cuales);
                }));
        if (este == null) return;
        Button guardar = este.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable revisar = () -> guardar.setEnabled(casillas.stream().anyMatch(CheckBox::isChecked)); // al menos uno
        for (CheckBox c : casillas) c.setOnCheckedChangeListener((v, si) -> revisar.run());
        revisar.run();
    }

    private void editarAparato(Lugares.Lugar l, Lugares.Aparato a) {
        List<String> textos = new ArrayList<>();
        List<Runnable> acciones = new ArrayList<>();
        textos.add(getString(R.string.cambiar_nombre));
        List<String> usados = l.nombres(a);
        usados.add(getString(R.string.juntos)); // es el otro botón de la fila
        acciones.add(() -> cambiarNombre(R.string.cambiar_nombre, a.nombre, usados, n -> a.nombre = n));
        if (l.aparatos.indexOf(a) > 0) {
            textos.add(getString(R.string.adelantar, l.aparatos.get(l.aparatos.indexOf(a) - 1).nombre));
            acciones.add(() -> {
                l.adelantar(a);
                usar(l);
            });
        }
        if (a.mando != null && emisor.hay()) {
            textos.add(getString(R.string.cambiar_infrarrojo, a.marca));
            acciones.add(() -> ponerInfrarrojo(l, a, a.barra));
        }
        if (a.bt != null) {
            textos.add(getString(R.string.quitar_bluetooth));
            acciones.add(() -> confirmarQuitar(getString(R.string.quitar_bluetooth_titulo, a.nombre), R.string.quitar_bluetooth_detalle, () -> {
                a.bt = null;
                usar(l);
            }));
        } else if (a.tele != null && bluetooth != null) {
            textos.add(getString(R.string.bluetooth_titulo));
            acciones.add(() -> ofrecerBluetooth(a));
        }
        if (lugares.lista.size() > 1) {
            textos.add(getString(R.string.mover_a));
            acciones.add(() -> elegirDestino(l, a));
        }
        if (l.aparatos.size() > 1) { // con uno solo, quitarlo es borrar el lugar
            textos.add(getString(R.string.quitar_aparato));
            acciones.add(() -> confirmarQuitar(getString(R.string.quitar_titulo, a.nombre),
                    a.tele == null ? R.string.quitar_infrarrojo_detalle : R.string.quitar_wifi_detalle, () -> {
                        l.quitar(a);
                        usar(l);
                    }));
        }
        mostrar(new AlertDialog.Builder(this).setTitle(a.nombre)
                .setItems(textos.toArray(new String[0]), (d, i) -> acciones.get(i).run()).setNegativeButton(R.string.cancelar, null));
    }

    private void elegirDestino(Lugares.Lugar desde, Lugares.Aparato a) {
        List<Lugares.Lugar> otros = new ArrayList<>(lugares.lista);
        otros.remove(desde);
        List<String> textos = new ArrayList<>();
        for (Lugares.Lugar l : otros) textos.add(l.nombre);
        mostrar(new AlertDialog.Builder(this).setTitle(getString(desde.aparatos.size() == 1 ? R.string.mover_titulo_ultimo : R.string.mover_titulo, a.nombre, desde.nombre))
                .setItems(textos.toArray(new String[0]), (d, i) -> mover(a, desde, otros.get(i))).setNegativeButton(R.string.cancelar, null));
    }

    private void confirmarQuitar(String titulo, int detalle, Runnable quitar) {
        mostrar(new AlertDialog.Builder(this).setTitle(titulo).setMessage(detalle).setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.quitar, (d, i) -> quitar.run()));
    }

    /** @param usados los que no se pueden repetir */
    private void cambiarNombre(int titulo, String actual, List<String> usados, Consumer<String> alCambiar) {
        EditText campo = campo(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 30);
        campo.setText(actual);
        campo.selectAll();
        AlertDialog este = mostrar(new AlertDialog.Builder(this).setTitle(titulo).setView(conMargen(campo))
                .setNegativeButton(R.string.cancelar, null).setPositiveButton(R.string.guardar, null));
        if (este == null) return;
        este.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String nuevo = campo.getText().toString().trim();
            if (nuevo.isEmpty() || usados.stream().anyMatch(nuevo::equalsIgnoreCase)) {
                campo.setError(getString(nuevo.isEmpty() ? R.string.nombre_vacio : R.string.nombre_usado));
                return;
            }
            alCambiar.accept(nuevo);
            lugares.guardar();
            mostrarLugar(lugares.actual());
            este.dismiss();
        });
    }

    // --- emparejar por Wi-Fi ---

    private void pedirIp(Lugares.Lugar destino) {
        EditText campo = campo(InputType.TYPE_CLASS_PHONE, 15);
        AlertDialog este = mostrar(new AlertDialog.Builder(this).setTitle(R.string.direccion).setView(conMargen(campo))
                .setNegativeButton(R.string.cancelar, null).setPositiveButton(R.string.seguir, null));
        if (este == null) return;
        este.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String ip = campo.getText().toString().trim();
            if (!ip.matches("((25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(?!$)|$)){4}")) {
                campo.setError(getString(R.string.ip_mala));
                return;
            }
            este.dismiss();
            emparejar(destino, new Lugares.Tele(ip, ip, null));
        });
    }

    private void ofrecerEmparejar(Lugares.Lugar destino, Lugares.Tele t) {
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.sin_permiso).setMessage(R.string.emparejar_detalle)
                .setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.emparejar, (d, i) -> emparejar(destino, t)));
    }

    private void emparejar(Lugares.Lugar destino, Lugares.Tele t) {
        cancelarEmparejamiento();
        desconectar();
        cerrarBluetooth();
        emparejando = true;
        estado.setText(R.string.emparejando);
        final int este = ++intento;
        mostrar(new AlertDialog.Builder(this).setTitle(t.nombre).setMessage(R.string.pidiendo)
                .setNegativeButton(R.string.cancelar, (d, i) -> dejarDeEmparejar()).setCancelable(false));
        new Thread(() -> {
            try {
                Emparejador e = new Emparejador(lugares.identidad()); // la primera vez crea la clave, y tarda
                interfaz.post(() -> {
                    if (intento == este) emparejador = e;
                    else cerrar(e);
                });
                e.pedirCodigo(t.ip, Build.MODEL);
                interfaz.post(() -> {
                    if (intento == este) pedirCodigo(destino, t, e);
                });
            } catch (IOException | GeneralSecurityException e) {
                interfaz.post(() -> {
                    if (intento == este) fallo(e);
                });
            }
        }, "control-emparejar").start();
    }

    private void pedirCodigo(Lugares.Lugar destino, Lugares.Tele t, Emparejador e) {
        EditText campo = campo(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, 6);
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.codigo_titulo).setView(conMargen(campo))
                .setNegativeButton(R.string.cancelar, (d, i) -> dejarDeEmparejar())
                .setPositiveButton(R.string.emparejar, null).setCancelable(false));
        View boton = dialogo.getButton(AlertDialog.BUTTON_POSITIVE);
        campo.setOnEditorActionListener((v, a, x) -> boton.isEnabled() && boton.performClick());
        boton.setOnClickListener(v -> {
            boton.setEnabled(false);
            String codigo = campo.getText().toString().trim();
            new Thread(() -> {
                try {
                    String huella = e.confirmar(codigo);
                    interfaz.post(() -> {
                        if (emparejador != e) return;
                        cancelarEmparejamiento();
                        dialogo.dismiss();
                                        Lugares.Aparato a = lugares.ponerTele(destino, new Lugares.Tele(t.nombre, t.ip, huella), t.huella);
                        conectar();
                        if (t.huella == null) ofrecerTele(lugares.actual(), a);
                    });
                } catch (Emparejador.CodigoIncorrecto x) {
                    interfaz.post(() -> {
                        boton.setEnabled(true);
                        campo.setError(getString(R.string.codigo_malo));
                    });
                } catch (IOException | GeneralSecurityException x) {
                    interfaz.post(() -> {
                        if (emparejador == e) fallo(x);
                    });
                }
            }, "control-codigo").start();
        });
    }

    private void fallo(Exception e) {
        dejarDeEmparejar();
        mostrar(new AlertDialog.Builder(this).setMessage(getString(R.string.emparejar_fallo, e.getMessage()))
                .setPositiveButton(R.string.seguir, null));
    }

    /** Cancela y vuelve a la tele que se estaba usando. */
    private void dejarDeEmparejar() {
        cancelarEmparejamiento();
        conectar();
    }

    private void cancelarEmparejamiento() {
        emparejando = false;
        intento++;
        if (emparejador != null) cerrar(emparejador);
        emparejador = null;
    }

    private static void cerrar(Emparejador e) {
        new Thread(() -> {
            try {
                e.close();
            } catch (IOException x) {
                // Se estaba cerrando de todas formas.
            }
        }).start();
    }

    // --- actualizar la app ---

    private void buscarActualizacion() {
        esperarVersion(getString(R.string.buscando_actualizacion));
        actualizador.comprobar(MANIFIESTO, new Actualizador.AlComprobar() {
            @Override public void hayVersion(Actualizador.Oferta nueva) {
                ofrecerVersion(nueva);
            }

            @Override public void alDia() {
                avisar(getString(R.string.al_dia, actualizador.versionNombre()));
            }

            @Override public void fallo() {
                avisar(getString(R.string.no_se_pudo_comprobar));
            }
        });
    }

    private void ofrecerVersion(Actualizador.Oferta nueva) {
        mostrar(new AlertDialog.Builder(this).setTitle(getString(R.string.hay_version, nueva.version)).setMessage(nueva.notas)
                .setNegativeButton(R.string.ahora_no, null).setPositiveButton(R.string.actualizar, null));
        AlertDialog este = dialogo;
        // El aviso sigue abierto mientras se da el permiso en los ajustes: al volver se pulsa otra vez.
        este.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (actualizador.puedeInstalar()) {
                descargarVersion(nueva);
                return;
            }
            boolean abierto = Actualizador.abrirPermisoDeInstalacion(this);
            este.setMessage(getString(abierto ? R.string.falta_permiso : R.string.sin_ajuste_permiso));
            if (abierto) Toast.makeText(this, R.string.active_permiso, Toast.LENGTH_LONG).show();
        });
    }

    private void descargarVersion(Actualizador.Oferta nueva) {
        esperarVersion(getString(R.string.descargando, nueva.version, 0));
        AlertDialog este = esperaVersion;
        actualizador.descargarEInstalar(nueva, new Actualizador.AlDescargar() {
            @Override public void avance(int porcentaje) {
                este.setMessage(getString(R.string.descargando, nueva.version, porcentaje));
            }

            @Override public void instalando() {
                este.dismiss(); // sigue Android, con su propia confirmación
            }

            @Override public void fallo() {
                avisar(getString(R.string.descarga_fallida));
            }
        });
    }

    private void esperarVersion(String mensaje) {
        mostrar(new AlertDialog.Builder(this).setMessage(mensaje).setNegativeButton(R.string.cancelar, null));
        AlertDialog este = esperaVersion = dialogo;
        este.setCanceledOnTouchOutside(false);
        este.setOnDismissListener(d -> {
            if (esperaVersion != este) return;
            esperaVersion = null;
            actualizador.cancelar();
        });
    }

    private void avisar(String mensaje) {
        mostrar(new AlertDialog.Builder(this).setMessage(mensaje).setPositiveButton(R.string.seguir, null));
    }

    // --- diálogos ---

    /** Un cuadro a la vez: cierra el anterior. Null si la pantalla ya se está yendo. */
    AlertDialog mostrar(AlertDialog.Builder b) {
        if (dialogo != null) dialogo.dismiss();
        alEncontrar = null;
        if (isFinishing() || isDestroyed()) return null;
        return dialogo = b.show();
    }

    EditText campo(int tipo, int largo) {
        EditText c = new EditText(this);
        c.setInputType(tipo);
        c.setFilters(new InputFilter[] {new InputFilter.LengthFilter(largo)});
        c.setSingleLine(true);
        c.requestFocus();
        return c;
    }

    View conMargen(View v) {
        FrameLayout f = new FrameLayout(this);
        int m = Math.round(20 * getResources().getDisplayMetrics().density);
        f.setPadding(m, m / 2, m, 0);
        f.addView(v);
        return f;
    }
}
