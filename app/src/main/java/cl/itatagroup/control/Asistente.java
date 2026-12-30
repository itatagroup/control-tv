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

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import cl.itatagroup.control.infrarrojo.Catalogo;
import cl.itatagroup.control.infrarrojo.Mando;
import cl.itatagroup.control.infrarrojo.Senal;

/**
 * Agregar una tele por infrarrojo: la marca, después el volumen y después el encendido. El volumen va primero porque se puede
 * repetir mientras se busca hacia dónde apuntar: sin eso, un «no reaccionó» no dice si falló el código o la puntería.
 */
final class Asistente {
    interface AlTerminar { void lista(String marca, Mando mando); }

    private static final int PRUEBAS = 8, CADA_MS = 900;

    private final Principal pantalla;
    private final Emisor emisor;
    private final Handler interfaz = new Handler(Looper.getMainLooper());
    private AlTerminar alTerminar;
    private String marca;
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

    void empezar(AlTerminar alTerminar) {
        this.alTerminar = alTerminar;
        elegirMarca();
    }

    private void elegirMarca() {
        Map<String, List<Mando>> marcas;
        try {
            marcas = Catalogo.leer(pantalla.getResources().openRawResource(R.raw.teles));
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
        AlertDialog este = pantalla.mostrar(new AlertDialog.Builder(pantalla).setTitle(R.string.marca_titulo)
                .setView(pantalla.conMargen(caja)).setNegativeButton(R.string.cancelar, null));
        if (este == null) return;
        lista.setOnItemClickListener((l, v, i, id) -> {
            marca = nombres.getItem(i);
            probar(Mando.SUBIR, marcas.get(marca), 0);
        });
    }

    /**
     * Pregunta por el código número {@code i} entre los distintos que esos controles usan para la tecla; cada «Sí» deja solo los
     * que lo comparten.
     */
    private void probar(int tecla, List<Mando> controles, int i) {
        boolean volumen = tecla == Mando.SUBIR;
        Map<String, List<Mando>> distintos = distintos(tecla, controles);
        if (i >= distintos.size()) {
            if (volumen) ningunoSirvio(controles);
            else if (tecla == Mando.ENCENDER) guardarSinEncendido(controles);
            else afinar(tecla, sin(tecla, controles));
            return;
        }
        List<Mando> estos = new ArrayList<>(distintos.values()).get(i);
        int[] textos = volumen ? new int[] {R.string.probar_volumen, R.string.probar_volumen_detalle}
                : tecla == Mando.ENCENDER ? new int[] {R.string.probar_encendido, R.string.probar_encendido_detalle}
                : tecla == Mando.ENTRADA ? new int[] {R.string.probar_entrada, R.string.probar_entrada_detalle}
                : new int[] {R.string.probar_menu, R.string.probar_menu_detalle};
        AlertDialog este = pantalla.mostrar(new AlertDialog.Builder(pantalla).setTitle(textos[0])
                .setMessage(pantalla.getString(textos[1]) + "\n\n" + pantalla.getString(R.string.codigo_de, i + 1, distintos.size()))
                .setNeutralButton(R.string.probar, null)
                .setNegativeButton(R.string.no_reacciono, (d, b) -> probar(tecla, controles, i + 1))
                .setPositiveButton(R.string.reacciono, (d, b) -> {
                    if (volumen) {
                        probar(Mando.ENCENDER, estos, 0);
                        return;
                    }
                    // Los que no traen la tecla no la contradicen: quedan al final, para completar.
                    List<Mando> quedan = new ArrayList<>(estos);
                    for (Mando m : controles) if (m.senal(tecla) == null) quedan.add(m);
                    afinar(tecla, quedan);
                }));
        if (este == null) return;
        este.setCanceledOnTouchOutside(false);
        este.setOnDismissListener(d -> parar());
        Button si = este.getButton(AlertDialog.BUTTON_POSITIVE), no = este.getButton(AlertDialog.BUTTON_NEGATIVE),
                probar = este.getButton(AlertDialog.BUTTON_NEUTRAL);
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

    private static Map<String, List<Mando>> distintos(int tecla, List<Mando> controles) {
        Map<String, List<Mando>> r = new LinkedHashMap<>();
        for (Mando m : controles) {
            if (m.senal(tecla) != null) r.computeIfAbsent(m.senal(tecla).toString(), x -> new ArrayList<>()).add(m);
        }
        return r;
    }

    /**
     * Controles con el mismo volumen y encendido pueden diferir en lo demás. Se pregunta solo si hay más de un código, y se
     * completa lo que al primero le falte con lo que traigan los otros.
     */
    private void afinar(int anterior, List<Mando> controles) {
        for (int tecla : new int[] {Mando.ENTRADA, Mando.MENU}) {
            if (tecla == anterior || anterior == Mando.MENU || distintos(tecla, controles).size() < 2) continue;
            probar(tecla, controles, 0);
            return;
        }
        alTerminar.lista(marca, Mando.juntar(controles));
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

    private void ningunoSirvio(List<Mando> controles) {
        pantalla.mostrar(new AlertDialog.Builder(pantalla).setTitle(pantalla.getString(R.string.ninguno_titulo, marca))
                .setMessage(R.string.ninguno_detalle)
                .setNeutralButton(R.string.cancelar, null)
                .setNegativeButton(R.string.otra_marca, (d, i) -> elegirMarca())
                .setPositiveButton(R.string.probar_de_nuevo, (d, i) -> probar(Mando.SUBIR, controles, 0)));
    }

    private void guardarSinEncendido(List<Mando> controles) {
        pantalla.mostrar(new AlertDialog.Builder(pantalla).setTitle(R.string.sin_encendido_titulo).setMessage(R.string.sin_encendido_detalle)
                .setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.guardar, (d, i) -> afinar(Mando.ENCENDER, sin(Mando.ENCENDER, controles))));
    }
}
