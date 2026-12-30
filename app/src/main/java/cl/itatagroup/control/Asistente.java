package cl.itatagroup.control;

import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import cl.itatagroup.control.infrarrojo.Catalogo;
import cl.itatagroup.control.infrarrojo.Mando;
import cl.itatagroup.control.infrarrojo.Senal;

/**
 * Agregar una tele o una barra de sonido por infrarrojo: la marca, el volumen, lo que distinga a controles parecidos y el encendido. El volumen va
 * primero porque se puede repetir mientras se busca hacia dónde apuntar: sin eso, un «no reaccionó» no dice si falló el código o la
 * puntería. El encendido va al final porque la deja apagada. En cada paso se puede volver al anterior.
 */
final class Asistente {
    interface AlTerminar { void lista(String marca, Mando mando); }

    private static final int PRUEBAS = 8, CADA_MS = 900;
    /** En orden. Entrada y menú se preguntan solo si hay más de un código posible. */
    private static final int[] TECLAS = {Mando.SUBIR, Mando.ENTRADA, Mando.MENU, Mando.ENCENDER};

    private final Principal pantalla;
    private final Emisor emisor;
    private final Handler interfaz = new Handler(Looper.getMainLooper());
    private AlTerminar alTerminar;
    private String marca;
    private boolean barra;
    /** «la tele» o «la barra de sonido», para los textos. */
    private String cual;
    /** Los pasos dados; el último es el que está en pantalla. */
    private final Deque<Runnable> pasos = new ArrayDeque<>();
    /** Se le subió el volumen y falta bajárselo. */
    private Mando porBajar;

    Asistente(Principal pantalla, Emisor emisor) {
        this.pantalla = pantalla;
        this.emisor = emisor;
    }

    /** Deja de emitir, si estaba probando. */
    void parar() {
        interfaz.removeCallbacksAndMessages(null);
        if (porBajar != null) emisor.pulsar(porBajar.senal(Mando.BAJAR), false, false);
        porBajar = null;
    }

    void empezar(boolean barra, AlTerminar alTerminar) {
        this.barra = barra;
        cual = pantalla.getString(barra ? R.string.la_barra : R.string.la_tele);
        this.alTerminar = alTerminar;
        elegirMarca();
    }

    private void ir(Runnable paso) {
        pasos.push(paso);
        paso.run();
    }

    private void volver() {
        pasos.pop();
        if (pasos.isEmpty()) elegirMarca();
        else pasos.peek().run();
    }

    private void elegirMarca() {
        pasos.clear();
        Map<String, List<Mando>> marcas;
        try {
            marcas = Catalogo.leer(pantalla.getResources().openRawResource(barra ? R.raw.barras : R.raw.teles));
        } catch (IOException e) {
            throw new IllegalStateException(e); // viene dentro de la app
        }
        ArrayAdapter<String> nombres = new ArrayAdapter<>(pantalla, android.R.layout.simple_list_item_1, new ArrayList<>(marcas.keySet()));
        EditText filtro = pantalla.campo(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 30);
        filtro.setHint(R.string.buscar_marca);
        filtro.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                nombres.getFilter().filter(s.toString().trim());
            }
        });
        ListView lista = new ListView(pantalla);
        lista.setAdapter(nombres);
        LinearLayout caja = new LinearLayout(pantalla);
        caja.setOrientation(LinearLayout.VERTICAL);
        caja.addView(filtro);
        caja.addView(lista);
        AlertDialog este = pantalla.mostrar(new AlertDialog.Builder(pantalla).setTitle(pantalla.getString(R.string.marca_titulo, cual))
                .setView(pantalla.conMargen(caja)).setNegativeButton(R.string.cancelar, null));
        if (este == null) return;
        lista.setOnItemClickListener((l, v, i, id) -> {
            marca = nombres.getItem(i);
            List<Mando> controles = marcas.get(marca);
            ir(() -> probar(0, controles, 0));
        });
    }

    /**
     * Pregunta por el código número {@code i} entre los distintos que esos controles usan para {@code TECLAS[cual]}; un «Sí» deja
     * solo los que lo comparten.
     */
    private void probar(int cual, List<Mando> controles, int i) {
        int tecla = TECLAS[cual];
        boolean volumen = tecla == Mando.SUBIR;
        Map<String, List<Mando>> distintos = distintos(tecla, controles);
        if (i >= distintos.size()) {
            if (volumen) ningunoSirvio();
            else if (tecla == Mando.ENCENDER) guardarSinEncendido(controles);
            else ningunoDistingue(cual, controles);
            return;
        }
        List<Mando> estos = new ArrayList<>(distintos.values()).get(i);
        int[] textos = volumen ? new int[] {R.string.probar_volumen, R.string.probar_volumen_detalle}
                : tecla == Mando.ENCENDER ? new int[] {R.string.probar_encendido, R.string.probar_encendido_detalle}
                : tecla == Mando.ENTRADA ? new int[] {R.string.probar_entrada, R.string.probar_entrada_detalle}
                : new int[] {R.string.probar_menu, R.string.probar_menu_detalle};
        TextView detalle = new TextView(pantalla);
        detalle.setTextSize(16);
        detalle.setText(pantalla.getString(textos[1], this.cual) + "\n\n" + pantalla.getString(R.string.codigo_de, i + 1, distintos.size()) + "\n");
        Button probar = new Button(pantalla);
        probar.setText(R.string.probar);
        LinearLayout caja = new LinearLayout(pantalla);
        caja.setOrientation(LinearLayout.VERTICAL);
        caja.addView(detalle);
        caja.addView(probar);
        ScrollView rollo = new ScrollView(pantalla); // con letra grande no cabe en teléfonos chicos
        rollo.addView(pantalla.conMargen(caja));
        AlertDialog este = pantalla.mostrar(new AlertDialog.Builder(pantalla).setTitle(pantalla.getString(textos[0], this.cual)).setView(rollo)
                .setNeutralButton(R.string.anterior, (d, b) -> volver())
                .setNegativeButton(R.string.no_reacciono, (d, b) -> ir(() -> probar(cual, controles, i + 1)))
                .setPositiveButton(R.string.reacciono, (d, b) -> {
                    // Los que no traen la tecla no la contradicen: quedan al final, para completar.
                    List<Mando> quedan = new ArrayList<>(estos);
                    for (Mando m : controles) if (m.senal(tecla) == null) quedan.add(m);
                    seguir(cual, quedan);
                }));
        if (este == null) return;
        este.setCanceledOnTouchOutside(false);
        // El atrás del teléfono; con muchos códigos de volumen, retroceder de a uno para salir sería eterno.
        este.setOnCancelListener(d -> {
            if (volumen) elegirMarca();
            else volver();
        });
        este.setOnDismissListener(d -> parar());
        Button si = este.getButton(AlertDialog.BUTTON_POSITIVE), no = este.getButton(AlertDialog.BUTTON_NEGATIVE);
        si.setEnabled(false);
        no.setEnabled(false);
        probar.setOnClickListener(v -> {
            si.setEnabled(true);
            no.setEnabled(true);
            parar();
            if (volumen) subirYBajar(estos.get(0), PRUEBAS);
            else emisor.pulsar(estos.get(0).senal(tecla), tecla == Mando.ENCENDER, false);
        });
    }

    /** La pregunta que viene, o el final: el primer control, completado con los botones que solo traigan los otros. */
    private void seguir(int cual, List<Mando> controles) {
        for (int c = cual + 1; c < TECLAS.length; c++) {
            if (TECLAS[c] != Mando.ENCENDER && distintos(TECLAS[c], controles).size() < 2) continue;
            int esta = c;
            ir(() -> probar(esta, controles, 0));
            return;
        }
        alTerminar.lista(marca, Mando.juntar(controles));
    }

    private static Map<String, List<Mando>> distintos(int tecla, List<Mando> controles) {
        Map<String, List<Mando>> r = new LinkedHashMap<>();
        for (Mando m : controles) {
            if (m.senal(tecla) != null) r.computeIfAbsent(m.senal(tecla).toString(), x -> new ArrayList<>()).add(m);
        }
        return r;
    }

    private static List<Mando> sin(int tecla, List<Mando> controles) {
        List<Mando> r = new ArrayList<>();
        for (Mando m : controles) r.add(m.sin(tecla));
        return r;
    }

    /** Alterna para que el volumen quede donde estaba. */
    private void subirYBajar(Mando m, int faltan) {
        if (faltan == 0) return;
        boolean sube = faltan % 2 == 0;
        emisor.pulsar(m.senal(sube ? Mando.SUBIR : Mando.BAJAR), false, false);
        porBajar = sube ? m : null;
        interfaz.postDelayed(() -> subirYBajar(m, faltan - 1), CADA_MS);
    }

    private void ningunoSirvio() {
        paso(new AlertDialog.Builder(pantalla).setTitle(pantalla.getString(R.string.ninguno_titulo, marca))
                .setMessage(R.string.ninguno_detalle).setPositiveButton(R.string.otra_marca, (d, i) -> elegirMarca()));
    }

    /** El botón queda sin código: el que hay sería de otro control. */
    private void ningunoDistingue(int cual, List<Mando> controles) {
        paso(new AlertDialog.Builder(pantalla).setTitle(R.string.sin_ese_boton).setMessage(R.string.sin_ese_boton_detalle)
                .setPositiveButton(R.string.seguir, (d, i) -> seguir(cual, sin(TECLAS[cual], controles))));
    }

    private void guardarSinEncendido(List<Mando> controles) {
        paso(new AlertDialog.Builder(pantalla).setTitle(R.string.sin_encendido_titulo).setMessage(pantalla.getString(R.string.sin_encendido_detalle, cual))
                .setPositiveButton(R.string.guardar, (d, i) -> alTerminar.lista(marca, Mando.juntar(sin(Mando.ENCENDER, controles)))));
    }

    private void paso(AlertDialog.Builder b) {
        AlertDialog este = pantalla.mostrar(b.setNeutralButton(R.string.anterior, (d, i) -> volver()));
        if (este == null) return;
        este.setCanceledOnTouchOutside(false);
        este.setOnCancelListener(d -> volver());
    }
}
