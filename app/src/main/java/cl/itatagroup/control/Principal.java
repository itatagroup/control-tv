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
import cl.itatagroup.control.infrarrojo.Mando;
import cl.itatagroup.control.infrarrojo.Senal;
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
    private Lugares lugares;
    private Emisor emisor;
    private Asistente asistente;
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
        buscador = new Buscador(this, this::cambiaronEncontradas);
        prepararBotones((ViewGroup) findViewById(android.R.id.content));
        findViewById(R.id.tele).setOnClickListener(v -> elegirLugar());
        findViewById(R.id.enviar).setOnClickListener(v -> enviarTexto());
        findViewById(R.id.encender).setOnClickListener(v -> encenderOApagar());
        findViewById(R.id.encender).setOnLongClickListener(v -> elegirQueEncender());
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
        if (t == null || !visible) return;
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
                    estado.setText(sinPermiso ? R.string.sin_permiso : lugar.mando == null ? R.string.sin_conexion : R.string.solo_infrarrojo);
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

    /** Los botones y textos que corresponden a lo que hay en el lugar. */
    private void mostrarLugar(Lugares.Lugar l) {
        boolean wifi = l != null && l.tele != null, infrarrojo = l != null && l.mando != null;
        nombre.setText(l == null ? getString(R.string.app_name) : l.nombre);
        if (l == null) estado.setText(R.string.sin_lugar);
        else if (wifi) estado.setText(R.string.conectando);
        else estado.setText(getString(R.string.por_infrarrojo, l.marca));
        // Abrir apps y escribir solo se puede por Wi-Fi; en su sitio van los canales.
        boolean soloInfrarrojo = infrarrojo && !wifi;
        findViewById(R.id.fila_apps).setVisibility(soloInfrarrojo ? View.GONE : View.VISIBLE);
        findViewById(R.id.fila_texto).setVisibility(soloInfrarrojo ? View.GONE : View.VISIBLE);
        findViewById(R.id.fila_canales).setVisibility(soloInfrarrojo ? View.VISIBLE : View.GONE);
        findViewById(R.id.entrada).setVisibility(infrarrojo ? View.VISIBLE : View.GONE);
        for (View v : teclas) {
            boolean sirve = l == null || wifi && !soloDeTele(tecla(v)) || infrarrojo && l.mando.senal(tecla(v)) != null;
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

    /** El código infrarrojo si esa tecla va a la tele por esa vía; null si va por Wi-Fi o no va. */
    private Senal porInfrarrojo(int codigo) {
        Lugares.Lugar l = lugares.actual();
        if (l == null || l.mando == null) return null;
        boolean deLaTele = soloDeTele(codigo) || codigo == KeyEvent.KEYCODE_VOLUME_UP || codigo == KeyEvent.KEYCODE_VOLUME_DOWN
                || codigo == KeyEvent.KEYCODE_VOLUME_MUTE;
        return l.tele == null || deLaTele ? l.mando.senal(codigo) : null;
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
                    Senal s = porInfrarrojo(codigo);
                    if (s == null && (!conectada || soloDeTele(codigo))) return;
                    if (repite) {
                        if (s != null) emisor.pulsar(s, false, true);
                        else conexion.tecla(codigo, Conexion.CORTA);
                        interfaz.postDelayed(this, REPETIR_CADA_MS);
                    } else if (s == null) { // por infrarrojo no hay «mantener»: se manda al soltar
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
        Senal s = porInfrarrojo(codigo);
        Lugares.Lugar l = lugares.actual();
        if (s != null) emisor.pulsar(s, false, false);
        else if (l != null && l.mando != null && (l.tele == null || soloDeTele(codigo))) avisarCorto(R.string.sin_boton);
        else if (hayConexion()) conexion.tecla(codigo, Conexion.CORTA);
    }

    private void avisarCorto(int texto) {
        Toast.makeText(this, texto, Toast.LENGTH_SHORT).show();
    }

    private boolean hayConexion() {
        if (!conectada) avisarCorto(lugares.actual() == null ? R.string.sin_lugar : R.string.sin_conectar);
        return conectada;
    }

    /** Con una tele por infrarrojo el botón es de ella; mantenerlo apretado deja elegir. */
    private void encenderOApagar() {
        Lugares.Lugar l = lugares.actual();
        Senal s = l == null || l.mando == null ? null : l.mando.senal(Mando.ENCENDER);
        if (s != null) emisor.pulsar(s, true, false);
        else if (l != null && l.tele == null) avisarCorto(R.string.sin_boton);
        else encenderOApagarEquipo();
    }

    private boolean elegirQueEncender() {
        Lugares.Lugar l = lugares.actual();
        if (l == null || l.mando == null || l.tele == null || l.mando.senal(Mando.ENCENDER) == null) return false;
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.encender)
                .setItems(new String[] {getString(R.string.la_tele, l.marca), getString(R.string.el_equipo, l.tele.nombre)}, (d, i) -> {
                    if (i == 0) encenderOApagar();
                    else encenderOApagarEquipo();
                }));
        return true;
    }

    /** Apagar se confirma: hay equipos que cortan el Wi-Fi al dormirse y después no hay cómo despertarlos. */
    private void encenderOApagarEquipo() {
        if (!hayConexion()) return;
        if (!encendida) {
            conexion.tecla(KeyEvent.KEYCODE_POWER, Conexion.CORTA);
            return;
        }
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.apagar_titulo).setMessage(R.string.apagar_detalle)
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
            Senal s = porInfrarrojo(codigo);
            if (s != null) emisor.pulsar(s, false, e.getRepeatCount() > 0);
            else if (conectada) conexion.tecla(codigo, Conexion.CORTA);
            if (s != null || conectada) return true;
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

    private void agregar() {
        if (!emisor.hay()) {
            elegirEquipo(null);
            return;
        }
        mostrar(new AlertDialog.Builder(this).setTitle(R.string.agregar)
                .setItems(new String[] {getString(R.string.agregar_wifi), getString(R.string.agregar_infrarrojo)}, (d, i) -> {
                    if (i == 0) elegirEquipo(null);
                    else ponerInfrarrojo(null);
                }).setNegativeButton(R.string.cancelar, null));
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
            Lugares.Lugar l = destino == null ? new Lugares.Lugar(marca) : destino;
            l.marca = marca;
            l.mando = mando;
            usar(l);
            avisar(getString(R.string.infrarrojo_listo, marca));
        });
    }

    private void editar(Lugares.Lugar l) {
        List<String> textos = new ArrayList<>();
        List<Runnable> acciones = new ArrayList<>();
        textos.add(getString(R.string.cambiar_nombre));
        acciones.add(() -> cambiarNombre(l));
        if (emisor.hay()) {
            textos.add(l.mando == null ? getString(R.string.agregar_infrarrojo) : getString(R.string.cambiar_infrarrojo, l.marca));
            acciones.add(() -> ponerInfrarrojo(l));
        }
        if (l.tele == null) {
            textos.add(getString(R.string.agregar_wifi));
            acciones.add(() -> elegirEquipo(l));
        }
        if (l.tele != null && l.mando != null) {
            textos.add(getString(R.string.quitar_infrarrojo, l.marca));
            acciones.add(() -> {
                l.mando = null;
                l.marca = null;
                usar(l);
            });
            textos.add(getString(R.string.quitar_wifi, l.tele.nombre));
            acciones.add(() -> {
                l.tele = null;
                usar(l);
            });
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
