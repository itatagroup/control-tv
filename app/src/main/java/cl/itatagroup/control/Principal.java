package cl.itatagroup.control;

import android.app.Activity;
import android.app.AlertDialog;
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
import cl.itatagroup.control.protocolo.Conexion;
import cl.itatagroup.control.protocolo.Emparejador;
import cl.itatagroup.control.protocolo.Identidad;

/** La única pantalla: el control. Los botones dicen qué mandan en su {@code android:tag} del layout. */
public final class Principal extends Activity {
    private static final int REPETIR_TRAS_MS = 400, REPETIR_CADA_MS = 110, LARGA_TRAS_MS = 500, REINTENTAR_MS = 2000,
            RECHAZOS = 3;
    private static final String MANIFIESTO = "https://github.com/itatagroup/control-tv/releases/latest/download/version.json";

    private final Handler interfaz = new Handler(Looper.getMainLooper());
    private final Runnable reconectar = this::conectar;
    private Teles teles;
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
        teles = new Teles(this);
        buscador = new Buscador(this, this::cambiaronEncontradas);
        prepararBotones((ViewGroup) findViewById(android.R.id.content));
        findViewById(R.id.tele).setOnClickListener(v -> elegirTele());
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
        if (teles.actual() == null && (dialogo == null || !dialogo.isShowing())) elegirTele();
    }

    @Override protected void onStop() {
        visible = false;
        buscador.parar();
        desconectar();
        if (esperaVersion != null) esperaVersion.dismiss();
        super.onStop();
    }

    @Override protected void onDestroy() {
        cancelarEmparejamiento();
        if (dialogo != null) dialogo.dismiss();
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
        Teles.Tele t = teles.actual();
        nombre.setText(t == null ? getString(R.string.app_name) : t.nombre);
        estado.setText(t == null ? R.string.sin_tele : R.string.conectando);
        if (t == null || !visible) return;
        String vista = buscador.encontradas.get(t.nombre);
        final String ip = ipEnUso = vista == null ? t.ip : vista;
        final Identidad identidad;
        try {
            identidad = teles.identidad(); // ya existe: se creó al emparejar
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
                    if (!ip.equals(t.ip)) { // la huella ya confirmó que es ella
                        t.ip = ip;
                        teles.guardar();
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
                    estado.setText(sinPermiso ? R.string.sin_permiso : R.string.sin_conexion);
                    if (sinPermiso) {
                        rechazos = 0;
                        // Con otro cuadro abierto no se lo pisa: queda el texto, y al tocar la tele se vuelve a intentar.
                        if (dialogo == null || !dialogo.isShowing()) ofrecerEmparejar(new Teles.Tele(t.nombre, ip, t.huella));
                    } else interfaz.postDelayed(reconectar, REINTENTAR_MS);
                });
            }
        });
        conexion.abrir();
    }

    /** El router puede cambiarle la IP a la tele: se la reconoce por nombre, y la huella confirma que es ella. */
    private void cambiaronEncontradas() {
        Teles.Tele t = teles.actual();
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
            if (tag.startsWith("tecla:")) prepararTecla(v, Integer.parseInt(tag.substring(6)));
            else if (tag.startsWith("app:")) {
                v.setOnClickListener(x -> {
                    if (hayConexion()) conexion.abrirEnlace(tag.substring(4));
                });
            } else if (v instanceof ViewGroup) prepararBotones((ViewGroup) v);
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
            private final Runnable alMantener = new Runnable() {
                @Override public void run() {
                    if (!conectada) return;
                    if (repite) {
                        conexion.tecla(codigo, Conexion.CORTA);
                        interfaz.postDelayed(this, REPETIR_CADA_MS);
                    } else {
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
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
        if (hayConexion()) conexion.tecla(codigo, Conexion.CORTA);
    }

    private boolean hayConexion() {
        if (!conectada) Toast.makeText(this, R.string.sin_conectar, Toast.LENGTH_SHORT).show();
        return conectada;
    }

    /** Apagar se confirma: hay equipos que cortan el Wi-Fi al dormirse y después no hay cómo despertarlos. */
    private void encenderOApagar() {
        if (!hayConexion()) return;
        if (!encendida) {
            corta(KeyEvent.KEYCODE_POWER);
            return;
        }
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.apagar_titulo).setMessage(R.string.apagar_detalle)
                .setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.apagar, (d, i) -> corta(KeyEvent.KEYCODE_POWER)));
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
            Toast.makeText(this, R.string.escriba_antes, Toast.LENGTH_SHORT).show();
            campo.requestFocus();
            return;
        }
        if (!hayConexion()) return;
        conexion.abrirEnlace("https://www.youtube.com/results?search_query=" + Uri.encode(campo.getText().toString()));
        campo.setText("");
    }

    /** Los botones de volumen del teléfono mueven el de la tele. */
    @Override public boolean onKeyDown(int codigo, KeyEvent e) {
        if (conectada && (codigo == KeyEvent.KEYCODE_VOLUME_UP || codigo == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            conexion.tecla(codigo, Conexion.CORTA);
            return true;
        }
        return super.onKeyDown(codigo, e);
    }

    // --- elegir y emparejar ---

    private void elegirTele() {
        List<Teles.Tele> opciones = new ArrayList<>();
        ArrayAdapter<String> textos = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(R.string.elegir_tele)
                .setAdapter(textos, (d, i) -> {
                    Teles.Tele t = opciones.get(i);
                    if (t.huella == null) {
                        emparejar(t);
                    } else {
                        rechazos = 0;
                        teles.usar(t);
                        conectar();
                    }
                })
                .setPositiveButton(R.string.otra_ip, (d, i) -> pedirIp());
        Teles.Tele actual = teles.actual();
        if (actual != null) {
            b.setNeutralButton(R.string.olvidar, (d, i) -> {
                rechazos = 0;
                teles.olvidar(actual);
                conectar();
            });
        }
        mostrar(b);
        AlertDialog este = dialogo;
        alEncontrar = () -> {
            opciones.clear();
            opciones.addAll(teles.lista);
            for (Map.Entry<String, String> e : buscador.encontradas.entrySet()) {
                boolean conocida = false;
                for (Teles.Tele t : teles.lista) conocida |= t.nombre.equals(e.getKey()) || t.ip.equals(e.getValue());
                if (!conocida) opciones.add(new Teles.Tele(e.getKey(), e.getValue(), null));
            }
            textos.clear();
            for (Teles.Tele t : opciones) textos.add(t.nombre.equals(t.ip) ? t.ip : t.nombre + "\n" + t.ip);
            este.setTitle(opciones.isEmpty() ? R.string.buscando : R.string.elegir_tele);
        };
        alEncontrar.run();
        este.setOnDismissListener(d -> {
            if (dialogo == este) alEncontrar = null;
        });
    }

    private void pedirIp() {
        EditText campo = campo(InputType.TYPE_CLASS_PHONE, 15);
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.direccion).setView(conMargen(campo))
                .setNegativeButton(R.string.cancelar, null).setPositiveButton(R.string.seguir, null));
        AlertDialog este = dialogo;
        este.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String ip = campo.getText().toString().trim();
            if (!ip.matches("((25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(?!$)|$)){4}")) {
                campo.setError(getString(R.string.ip_mala));
                return;
            }
            este.dismiss();
            emparejar(new Teles.Tele(ip, ip, null));
        });
    }

    private void ofrecerEmparejar(Teles.Tele t) {
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.sin_permiso).setMessage(R.string.emparejar_detalle)
                .setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.emparejar, (d, i) -> emparejar(t)));
    }

    private void emparejar(Teles.Tele t) {
        cancelarEmparejamiento();
        desconectar();
        emparejando = true;
        estado.setText(R.string.emparejando);
        final int este = ++intento;
        mostrar(new AlertDialog.Builder(this).setTitle(t.nombre).setMessage(R.string.pidiendo)
                .setNegativeButton(R.string.cancelar, (d, i) -> dejarDeEmparejar()).setCancelable(false));
        new Thread(() -> {
            try {
                Emparejador e = new Emparejador(teles.identidad()); // la primera vez crea la clave, y tarda
                interfaz.post(() -> {
                    if (intento == este) emparejador = e;
                    else cerrar(e);
                });
                e.pedirCodigo(t.ip, Build.MODEL);
                interfaz.post(() -> {
                    if (intento == este) pedirCodigo(t, e);
                });
            } catch (IOException | GeneralSecurityException e) {
                interfaz.post(() -> {
                    if (intento == este) fallo(e);
                });
            }
        }, "control-emparejar").start();
    }

    private void pedirCodigo(Teles.Tele t, Emparejador e) {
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
                        teles.agregar(new Teles.Tele(t.nombre, t.ip, huella), t.huella);
                        conectar();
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

    private void mostrar(AlertDialog.Builder b) {
        if (dialogo != null) dialogo.dismiss();
        alEncontrar = null;
        if (isFinishing() || isDestroyed()) return;
        dialogo = b.show();
    }

    private EditText campo(int tipo, int largo) {
        EditText c = new EditText(this);
        c.setInputType(tipo);
        c.setFilters(new InputFilter[] {new InputFilter.LengthFilter(largo)});
        c.setSingleLine(true);
        c.requestFocus();
        return c;
    }

    private View conMargen(View v) {
        FrameLayout f = new FrameLayout(this);
        int m = Math.round(20 * getResources().getDisplayMetrics().density);
        f.setPadding(m, m / 2, m, 0);
        f.addView(v);
        return f;
    }
}
