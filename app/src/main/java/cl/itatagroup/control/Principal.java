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
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import cl.itatagroup.actualizacion.Actualizador;
import cl.itatagroup.control.infrarrojo.Mando;
import cl.itatagroup.control.infrarrojo.Senal;
import cl.itatagroup.control.protocolo.Conexion;
import cl.itatagroup.control.protocolo.Emparejador;
import cl.itatagroup.control.protocolo.Identidad;

/** La única pantalla: el control. Los botones dicen qué mandan en su {@code android:tag} del layout. */
public final class Principal extends Activity {
    private static final int REPETIR_TRAS_MS = 400, REPETIR_CADA_MS = 110, LARGA_TRAS_MS = 500, REINTENTAR_MS = 2000,
            RECHAZOS = 3, ESPERAR_WIFI_MS = 3000, TRAS_LA_TELE_MS = 1500, PEDIDO_PERMISO = 1, PEDIDO_ENCENDER = 2, PEDIDO_EQUIPO = 3;
    private static final String MANIFIESTO = "https://github.com/itatagroup/control-tv/releases/latest/download/version.json";

    private final Handler interfaz = new Handler(Looper.getMainLooper());
    private final Runnable reconectar = this::conectar;
    private Lugares lugares;
    private Emisor emisor;
    private Asistente asistente;
    /** Null si el teléfono no puede hacer de teclado Bluetooth. */
    private ControlBt bluetooth;
    /** El lugar al que se le está agregando el Bluetooth, mientras Android pregunta. */
    private Lugares.Lugar agregandoBt;
    /** Android está buscando equipos y todavía no muestra la lista. */
    private boolean buscandoBt;
    /** Cambia en cada búsqueda: los avisos de una anterior se descartan. */
    private int busquedaBt;
    private final Runnable abrirBluetooth = this::abrirBluetooth;
    /** Lo que falta mandarle al equipo después de encender o apagar la tele. */
    private Runnable trasLaTele;
    private Buscador buscador;
    private Conexion conexion;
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
    /** Ya corre el plazo que se le da al Wi-Fi antes de pasar a Bluetooth. */
    private boolean esperandoWifi;
    private boolean visible, conectada, encendida, emparejando;
    /** Veces seguidas que la tele colgó sin decir nada. */
    private int rechazos;
    /** La última IP que se intentó: la descubierta puede no ser todavía la guardada. */
    private String ipEnUso;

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
        ViewGroup selector = findViewById(R.id.selector);
        for (int i = 0; i < selector.getChildCount(); i++) { // en el orden de JUNTOS, TELE y EQUIPO
            int destino = i;
            selector.getChildAt(i).setOnClickListener(v -> {
                lugares.actual().destino = destino;
                lugares.guardar();
                acomodar(lugares.actual());
            });
        }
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
        if (trasLaTele != null) { // apagó y salió enseguida: que el equipo no quede encendido
            interfaz.removeCallbacks(trasLaTele);
            trasLaTele.run();
        }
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
        interfaz.removeCallbacks(reconectar);
        conectada = false;
        if (conexion != null) conexion.cerrar();
        conexion = null;
    }

    private void conectar() {
        if (emparejando) return;
        desconectar();
        Lugares.Lugar lugar = lugares.actual();
        mostrarLugar(lugar);
        Lugares.Tele t = lugar == null ? null : lugar.tele;
        if (t == null || !visible) {
            cerrarBluetooth();
            return;
        }
        prepararBluetooth(lugar);
        String vista = buscador.encontradas.get(t.nombre);
        final String ip = ipEnUso = vista == null ? t.ip : vista;
        final Identidad identidad;
        try {
            identidad = lugares.identidad(); // ya existe: se creó al emparejar
        } catch (GeneralSecurityException e) {
            estado.setText(String.valueOf(e.getMessage()));
            return;
        }
        Conexion[] esta = new Conexion[1];
        esta[0] = conexion = new Conexion(identidad, ip, t.huella, new Conexion.Oyente() {
            private void enInterfaz(Runnable r) {
                interfaz.post(() -> {
                    if (conexion == esta[0]) r.run();
                });
            }

            @Override public void lista() {
                enInterfaz(() -> {
                    conectada = true;
                    rechazos = 0;
                    if (agregandoBt == null) cerrarBluetooth(); // el Wi-Fi hace lo mismo y más
                    if (!ip.equals(t.ip)) { // la huella ya confirmó que es ella
                        t.ip = ip;
                        lugares.guardar();
                    }
                    estado.setText(R.string.conectada);
                });
            }

            @Override public void encendida(boolean si) {
                enInterfaz(() -> {
                    encendida = si;
                    estado.setText(si ? R.string.conectada : R.string.apagada);
                });
            }

            @Override public void volumen(int nivel, int maximo, boolean silencio) {
                enInterfaz(() -> {
                    if (conectada && maximo > 0) estado.setText(getString(R.string.volumen, silencio ? 0 : nivel, maximo));
                });
            }

            @Override public void caida(Conexion.Motivo motivo, String detalle) {
                enInterfaz(() -> {
                    conectada = false;
                    rechazos = motivo == Conexion.Motivo.COLGO ? rechazos + 1 : 0;
                    boolean sinPermiso = motivo == Conexion.Motivo.SIN_PERMISO || rechazos >= RECHAZOS;
                    estado.setText(sinPermiso ? R.string.sin_permiso : textoSinWifi(lugar));
                    if (sinPermiso) {
                        rechazos = 0;
                        // Con otro cuadro abierto no se lo pisa: queda el texto, y al tocar la tele se vuelve a intentar.
                        if (dialogo == null || !dialogo.isShowing()) ofrecerEmparejar(lugar, new Lugares.Tele(t.nombre, ip, t.huella));
                    } else interfaz.postDelayed(reconectar, REINTENTAR_MS);
                });
            }
        });
        conexion.abrir();
    }

    // --- Bluetooth, mientras no hay Wi-Fi ---

    private boolean porBluetooth() {
        Lugares.Lugar l = lugares.actual();
        return bluetooth != null && bluetooth.conectado() && l != null && l.bt != null && l.bt.equals(bluetooth.equipo());
    }

    private int textoSinWifi(Lugares.Lugar l) {
        if (bluetooth != null && l.bt != null && !ControlBt.permitido(this)) return R.string.sin_permiso_bt;
        return porBluetooth() ? R.string.por_bluetooth : l.mando == null ? R.string.sin_conexion : R.string.solo_infrarrojo;
    }

    /** Le da un rato al Wi-Fi. Se llama en cada reintento: si ya está abierto con ese equipo, no lo toca. */
    private void prepararBluetooth(Lugares.Lugar l) {
        if (bluetooth == null || agregandoBt != null) return;
        if (l.bt == null || bluetooth.equipo() != null && !l.bt.equals(bluetooth.equipo())) cerrarBluetooth();
        if (l.bt == null || bluetooth.equipo() != null || esperandoWifi) return;
        esperandoWifi = true;
        interfaz.postDelayed(abrirBluetooth, ESPERAR_WIFI_MS);
    }

    private void abrirBluetooth() {
        esperandoWifi = false;
        Lugares.Lugar l = lugares.actual();
        if (visible && !conectada && agregandoBt == null && l != null && l.bt != null) bluetooth.abrir(l.bt);
    }

    private void cerrarBluetooth() {
        esperandoWifi = false;
        interfaz.removeCallbacks(abrirBluetooth);
        if (bluetooth != null) bluetooth.cerrar();
    }

    private ControlBt.Oyente oyenteBluetooth() {
        return new ControlBt.Oyente() {
            @Override public void cambio(boolean si) {
                Lugares.Lugar l = agregandoBt;
                if (si && l != null) {
                    agregandoBt = null;
                    l.bt = bluetooth.equipo();
                    lugares.guardar();
                    if (conectada) cerrarBluetooth();
                    avisar(getString(R.string.bluetooth_listo, l.tele.nombre));
                }
                if (!conectada && lugares.actual() != null && lugares.actual().tele != null) estado.setText(si ? R.string.por_bluetooth : textoSinWifi(lugares.actual()));
            }

            @Override public void fallo() {
                agregandoBt = null;
                avisar(getString(R.string.bluetooth_fallo));
                if (!conectada) conectar();
            }
        };
    }

    /** Permiso, Bluetooth encendido y elegir el equipo: cada paso lo pregunta Android y vuelve por acá. */
    private void agregarBluetooth(Lugares.Lugar l) {
        agregandoBt = l;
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
        if (agregandoBt == null) { // Android rehízo la pantalla con la lista abierta: ya no se sabe para qué lugar era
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
        boolean wifi = l != null && l.tele != null, infrarrojo = l != null && l.mando != null;
        nombre.setText(l == null ? getString(R.string.app_name) : l.nombre);
        if (l == null) estado.setText(R.string.sin_lugar);
        else if (wifi) estado.setText(porBluetooth() ? R.string.por_bluetooth : R.string.conectando);
        else estado.setText(getString(R.string.por_infrarrojo, l.marca));
        acomodar(l);
    }

    /** Qué botones se ven y cuáles sirven, según lo que hay en el lugar y a quién le hablan. */
    private void acomodar(Lugares.Lugar l) {
        boolean infrarrojo = l != null && l.mando != null, dos = infrarrojo && l.tele != null;
        ViewGroup selector = findViewById(R.id.selector);
        selector.setVisibility(dos ? View.VISIBLE : View.GONE);
        for (int i = 0; i < selector.getChildCount(); i++) selector.getChildAt(i).setSelected(dos && l.destino == i);
        // Abrir apps y escribir solo se puede por Wi-Fi; en su sitio van los canales.
        boolean soloInfrarrojo = infrarrojo && (!dos || l.destino == Lugares.TELE);
        findViewById(R.id.fila_apps).setVisibility(soloInfrarrojo ? View.GONE : View.VISIBLE);
        findViewById(R.id.fila_texto).setVisibility(soloInfrarrojo ? View.GONE : View.VISIBLE);
        findViewById(R.id.fila_canales).setVisibility(soloInfrarrojo ? View.VISIBLE : View.GONE);
        findViewById(R.id.entrada).setVisibility(infrarrojo && !(dos && l.destino == Lugares.EQUIPO) ? View.VISIBLE : View.GONE);
        for (View v : teclas) {
            boolean sirve = l == null || porInfrarrojo(tecla(v)) != null || !deLaTele(tecla(v));
            v.setAlpha(sirve ? 1 : 0.35f);
        }
    }

    /** El router puede cambiarle la IP a la tele: se la reconoce por nombre, y la huella confirma que es ella. */
    private void cambiaronEncontradas() {
        Lugares.Tele t = lugares.actual() == null ? null : lugares.actual().tele;
        String ip = t == null ? null : buscador.encontradas.get(t.nombre);
        if (ip != null && !ip.equals(ipEnUso) && !conectada) {
            conectar(); // toma la IP nueva
        }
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
                    if (hayConexion()) conexion.abrirEnlace(tag.substring(4));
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

    /** Si esa tecla solo puede ir a la tele por infrarrojo, aunque su control no la tenga. */
    private boolean deLaTele(int codigo) {
        Lugares.Lugar l = lugares.actual();
        return l != null && l.mando != null && (l.tele == null || l.destino == Lugares.TELE || soloDeTele(codigo));
    }

    /** El código infrarrojo si esa tecla va a la tele por esa vía; null si va al equipo o no va. */
    private Senal porInfrarrojo(int codigo) {
        Lugares.Lugar l = lugares.actual();
        if (l == null || l.mando == null) return null;
        if (deLaTele(codigo)) return l.mando.senal(codigo);
        return l.destino == Lugares.JUNTOS && esVolumen(codigo) && l.volumen != Lugares.EQUIPO ? l.mando.senal(codigo) : null;
    }

    private boolean llegaAlEquipo(int codigo) {
        return conectada || porBluetooth() && ControlBt.sabe(codigo);
    }

    private void alEquipo(int codigo) {
        if (conectada) conexion.tecla(codigo, Conexion.CORTA);
        else bluetooth.tecla(codigo);
    }

    /** @param repetida viene de mantener apretado: si no se puede, no se avisa de nuevo */
    private void enviar(int codigo, boolean repetida) {
        Lugares.Lugar l = lugares.actual();
        Senal s = porInfrarrojo(codigo);
        if (s != null) {
            emisor.pulsar(s, false, repetida);
            boolean losDos = l.tele != null && l.destino == Lugares.JUNTOS && esVolumen(codigo) && l.volumen == Lugares.JUNTOS;
            if (losDos && llegaAlEquipo(codigo)) alEquipo(codigo);
        } else if (deLaTele(codigo)) {
            if (!repetida) avisarCorto(R.string.sin_boton);
        } else if (llegaAlEquipo(codigo)) {
            alEquipo(codigo);
        } else if (!repetida) {
            hayConexion(); // dice por qué no
        }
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
                    Senal s = porInfrarrojo(codigo);
                    if (s == null && (deLaTele(codigo) || !llegaAlEquipo(codigo))) return;
                    if (repite) {
                        enviar(codigo, true);
                        interfaz.postDelayed(this, REPETIR_CADA_MS);
                    } else if (s == null) { // por infrarrojo no hay «mantener»: se manda al soltar
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        largaBt = !conectada;
                        if (largaBt) {
                            bluetooth.apretar(codigo);
                            return;
                        }
                        larga = conexion;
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
        enviar(codigo, false);
    }

    private void avisarCorto(int texto) {
        Toast.makeText(this, texto, Toast.LENGTH_SHORT).show();
    }

    private boolean hayConexion() {
        if (!conectada) avisarCorto(lugares.actual() == null ? R.string.sin_lugar : porBluetooth() ? R.string.pide_wifi
                : lugares.actual().mando == null ? R.string.sin_conectar : R.string.sin_equipo);
        return conectada;
    }

    private void encenderOApagar() {
        Lugares.Lugar l = lugares.actual();
        boolean dos = l != null && l.tele != null && l.mando != null;
        Senal s = l == null || l.mando == null ? null : l.mando.senal(Mando.ENCENDER);
        if (s == null && deLaTele(KeyEvent.KEYCODE_POWER)) avisarCorto(R.string.sin_boton);
        else if (s == null || dos && l.destino == Lugares.EQUIPO) encenderOApagarEquipo();
        else if (!dos || l.destino == Lugares.TELE) emisor.pulsar(s, true, false);
        else if (l.encendido == null) preguntarEncendido(l);
        else encenderOApagarJuntos(l, s);
    }

    /**
     * La tele va primero: si el equipo se durmiera antes, algunos la apagan por HDMI y el infrarrojo la encendería de nuevo. Al equipo
     * se le manda dormir o despertar, que no alternan, porque la tele también puede haberlo hecho por HDMI.
     */
    private void encenderOApagarJuntos(Lugares.Lugar l, Senal s) {
        if (!emisor.pulsar(s, true, false) || l.encendido != Lugares.JUNTOS) return;
        if (trasLaTele != null) { // dos toques seguidos: la tele quedó como estaba, y el equipo también
            interfaz.removeCallbacks(trasLaTele);
            trasLaTele = null;
            return;
        }
        if (!conectada) {
            // Sin Wi-Fi suele estar dormido y lo despierta la tele. Por Bluetooth está despierto, y así no se lo puede dormir.
            if (porBluetooth()) avisarCorto(R.string.equipo_sigue);
            return;
        }
        Conexion esta = conexion;
        int tecla = encendida ? KeyEvent.KEYCODE_SLEEP : KeyEvent.KEYCODE_WAKEUP;
        trasLaTele = () -> {
            trasLaTele = null;
            if (conexion == esta && conectada) esta.tecla(tecla, Conexion.CORTA);
        };
        interfaz.postDelayed(trasLaTele, TRAS_LA_TELE_MS);
    }

    /** Una vez por lugar: dormir el equipo puede dejarlo sin Wi-Fi, y eso hay que saberlo antes. */
    private void preguntarEncendido(Lugares.Lugar l) {
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.encendido_titulo).setMessage(R.string.encendido_detalle)
                .setNeutralButton(R.string.cancelar, null)
                .setNegativeButton(R.string.solo_la_tele, (d, i) -> guardarEncendido(l, Lugares.TELE))
                .setPositiveButton(R.string.los_dos, (d, i) -> guardarEncendido(l, Lugares.JUNTOS)));
    }

    private void guardarEncendido(Lugares.Lugar l, int cual) {
        l.encendido = cual;
        lugares.guardar();
        encenderOApagar();
    }

    /** Apagar se confirma: hay equipos que cortan el Wi-Fi al dormirse y después no hay cómo despertarlos. */
    private void encenderOApagarEquipo() {
        if (!hayConexion()) return;
        if (!encendida) {
            conexion.tecla(KeyEvent.KEYCODE_POWER, Conexion.CORTA);
            return;
        }
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.apagar_titulo).setMessage(lugares.actual().mando == null ? R.string.apagar_detalle : R.string.apagar_detalle_con_tele)
                .setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.apagar, (d, i) -> {
                    if (hayConexion()) conexion.tecla(KeyEvent.KEYCODE_POWER, Conexion.CORTA);
                }));
    }

    private void enviarTexto() {
        EditText campo = findViewById(R.id.texto);
        if (campo.length() == 0 || !hayConexion()) return;
        conexion.texto(campo.getText().toString());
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
        if (!hayConexion()) return;
        conexion.abrirEnlace("https://www.youtube.com/results?search_query=" + Uri.encode(campo.getText().toString()));
        campo.setText("");
    }

    /** Los botones de volumen del teléfono mueven el de la tele. */
    @Override public boolean onKeyDown(int codigo, KeyEvent e) {
        if (codigo == KeyEvent.KEYCODE_VOLUME_UP || codigo == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (porInfrarrojo(codigo) != null || !deLaTele(codigo) && llegaAlEquipo(codigo)) {
                enviar(codigo, e.getRepeatCount() > 0);
                return true;
            }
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
    private void ofrecerTele(Lugares.Lugar l) {
        if (!emisor.hay() || l.mando != null) return;
        mostrar(new AlertDialog.Builder(this).setMessage(getString(R.string.ofrecer_tele, l.nombre))
                .setNegativeButton(R.string.ahora_no, null).setPositiveButton(R.string.sumar_tele, (d, i) -> ponerInfrarrojo(l)));
    }

    /** Todo lo que se puede sumar: primero al lugar en uso, después otro lugar. */
    private void agregar() {
        List<String> textos = new ArrayList<>();
        List<Runnable> acciones = new ArrayList<>();
        Lugares.Lugar l = lugares.actual();
        if (l != null && l.mando == null && emisor.hay()) {
            textos.add(getString(R.string.sumar_infrarrojo, l.nombre));
            acciones.add(() -> ponerInfrarrojo(l));
        }
        if (l != null && l.tele == null) {
            textos.add(getString(R.string.sumar_wifi, l.nombre));
            acciones.add(() -> elegirEquipo(l));
        }
        if (l != null && l.tele != null && l.bt == null && bluetooth != null) {
            textos.add(getString(R.string.sumar_bluetooth, l.nombre));
            acciones.add(() -> mostrar(new AlertDialog.Builder(this).setTitle(R.string.bluetooth_titulo).setMessage(R.string.bluetooth_detalle)
                    .setNegativeButton(R.string.cancelar, null).setPositiveButton(R.string.seguir, (d, i) -> agregarBluetooth(l))));
        }
        textos.add(getString(l == null ? R.string.agregar_wifi : R.string.otro_wifi));
        acciones.add(() -> elegirEquipo(null));
        if (emisor.hay()) {
            textos.add(getString(l == null ? R.string.agregar_infrarrojo : R.string.otro_infrarrojo));
            acciones.add(() -> ponerInfrarrojo(null));
        }
        if (acciones.size() == 1) {
            acciones.get(0).run();
            return;
        }
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.agregar)
                .setItems(textos.toArray(new String[0]), (d, i) -> acciones.get(i).run()).setNegativeButton(R.string.cancelar, null));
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
                } else if (l.tele != null && destino != null && l != destino) { // ya emparejado: se puede mover
                    textos.add(l.tele.nombre + "\n" + getString(R.string.mover_desde, l.nombre));
                    acciones.add(() -> {
                        rechazos = 0;
                        lugares.ponerTele(destino, l.tele, null);
                        conectar();
                    });
                }
            }
            for (Map.Entry<String, String> e : buscador.encontradas.entrySet()) {
                boolean conocido = false;
                for (Lugares.Lugar l : lugares.lista) {
                    conocido |= l.tele != null && (l.tele.nombre.equals(e.getKey()) || l.tele.ip.equals(e.getValue()));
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
        if (l.mando == null) return getString(R.string.solo_wifi, l.tele.ip);
        String ir = getString(R.string.por_infrarrojo, l.marca);
        return l.tele == null ? ir : ir + " · " + getString(R.string.por_wifi, l.tele.nombre);
    }

    private void usar(Lugares.Lugar l) {
        rechazos = 0;
        lugares.usar(l);
        conectar();
    }

    private void ponerInfrarrojo(Lugares.Lugar destino) {
        asistente.empezar((marca, mando) -> {
            Lugares.Lugar l = destino == null ? new Lugares.Lugar(nombreLibre(marca)) : destino;
            l.marca = marca;
            l.mando = mando;
            usar(l);
            Senal encender = mando.senal(Mando.ENCENDER);
            AlertDialog.Builder b = new AlertDialog.Builder(this).setPositiveButton(R.string.seguir, null)
                    .setMessage(getString(encender == null ? R.string.infrarrojo_listo_sin_encendido : R.string.infrarrojo_listo, marca));
            if (encender != null) b.setNeutralButton(R.string.encender_tele, (d, i) -> emisor.pulsar(encender, true, false));
            mostrar(b);
        });
    }

    private void editar(Lugares.Lugar l) {
        List<String> textos = new ArrayList<>();
        List<Runnable> acciones = new ArrayList<>();
        textos.add(getString(R.string.cambiar_nombre));
        acciones.add(() -> cambiarNombre(l));
        if (l.mando != null) {
            textos.add(getString(R.string.cambiar_infrarrojo, l.marca));
            acciones.add(() -> ponerInfrarrojo(l));
        }
        if (l.bt != null) {
            textos.add(getString(R.string.quitar_bluetooth));
            acciones.add(() -> {
                l.bt = null;
                usar(l);
            });
        }
        if (l.tele != null && l.mando != null) {
            String[] volumenes = {getString(R.string.los_dos), getString(R.string.la_tele, l.marca), getString(R.string.el_equipo, l.tele.nombre)};
            textos.add(getString(R.string.volumen_juntos, volumenes[l.volumen]));
            acciones.add(() -> mostrar(new AlertDialog.Builder(this).setTitle(R.string.volumen_titulo)
                    .setSingleChoiceItems(volumenes, l.volumen, (d, i) -> {
                        l.volumen = i;
                        lugares.guardar();
                        acomodar(lugares.actual());
                        d.dismiss();
                    }).setNegativeButton(R.string.cancelar, null)));
            String[] encendidos = {volumenes[0], volumenes[1]};
            textos.add(getString(R.string.encendido_juntos, l.encendido == null ? getString(R.string.preguntar) : encendidos[l.encendido]));
            acciones.add(() -> mostrar(new AlertDialog.Builder(this).setTitle(R.string.encendido_titulo)
                    .setSingleChoiceItems(encendidos, l.encendido == null ? -1 : l.encendido, (d, i) -> {
                        l.encendido = i;
                        lugares.guardar();
                        d.dismiss();
                    }).setNegativeButton(R.string.cancelar, null)));
            textos.add(getString(R.string.encender_juntos));
            acciones.add(() -> avisar(getString(R.string.encender_juntos_detalle)));
            textos.add(getString(R.string.quitar_infrarrojo, l.marca));
            acciones.add(() -> confirmarQuitar(getString(R.string.quitar_infrarrojo_titulo, l.marca), R.string.quitar_infrarrojo_detalle, () -> {
                l.quitarInfrarrojo();
                usar(l);
            }));
            textos.add(getString(R.string.quitar_wifi, l.tele.nombre));
            acciones.add(() -> confirmarQuitar(getString(R.string.quitar_wifi_titulo, l.tele.nombre), R.string.quitar_wifi_detalle, () -> {
                l.quitarTele();
                usar(l);
            }));
        }
        textos.add(getString(R.string.borrar_lugar));
        acciones.add(() -> mostrar(new AlertDialog.Builder(this).setTitle(getString(R.string.borrar_titulo, l.nombre))
                .setMessage(R.string.borrar_detalle).setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.borrar_lugar, (d, i) -> {
                    rechazos = 0;
                    lugares.borrar(l);
                    conectar();
                    if (lugares.actual() == null) elegirLugar();
                })));
        mostrar(new AlertDialog.Builder(this).setTitle(l.nombre)
                .setItems(textos.toArray(new String[0]), (d, i) -> acciones.get(i).run()).setNegativeButton(R.string.cancelar, null));
    }

    private void confirmarQuitar(String titulo, int detalle, Runnable quitar) {
        mostrar(new AlertDialog.Builder(this).setTitle(titulo).setMessage(detalle).setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.quitar, (d, i) -> quitar.run()));
    }

    /** La marca, con número si ya hay un lugar que se llama así. */
    private String nombreLibre(String marca) {
        String n = marca;
        for (int i = 2; hayLugar(n); i++) n = marca + " " + i;
        return n;
    }

    private boolean hayLugar(String nombre) {
        for (Lugares.Lugar l : lugares.lista) if (l.nombre.equals(nombre)) return true;
        return false;
    }

    private void cambiarNombre(Lugares.Lugar l) {
        EditText campo = campo(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 30);
        campo.setText(l.nombre);
        campo.selectAll();
        AlertDialog este = mostrar(new AlertDialog.Builder(this).setTitle(R.string.cambiar_nombre).setView(conMargen(campo))
                .setNegativeButton(R.string.cancelar, null).setPositiveButton(R.string.guardar, null));
        if (este == null) return;
        este.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String nuevo = campo.getText().toString().trim();
            if (nuevo.isEmpty()) {
                campo.setError(getString(R.string.nombre_vacio));
                return;
            }
            l.nombre = nuevo;
            lugares.guardar();
            nombre.setText(nuevo);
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
                        rechazos = 0;
                        lugares.ponerTele(destino, new Lugares.Tele(t.nombre, t.ip, huella), t.huella);
                        conectar();
                        if (t.huella == null) ofrecerTele(lugares.actual());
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
