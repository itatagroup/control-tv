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

    Asistente(Principal pantalla, Emisor emisor) {
        this.pantalla = pantalla;
        this.emisor = emisor;
    }

    /** Deja de emitir, si estaba probando. */
    void parar() {
        interfaz.removeCallbacksAndMessages(null);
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

    /** Pregunta por el código número {@code i} entre los distintos que esos controles usan para la tecla. */
    private void probar(int tecla, List<Mando> controles, int i) {
        boolean volumen = tecla == Mando.SUBIR;
        Map<String, List<Mando>> distintos = new LinkedHashMap<>();
        for (Mando m : controles) distintos.computeIfAbsent(m.senal(tecla).toString(), x -> new ArrayList<>()).add(m);
        if (i >= distintos.size()) {
            if (volumen) ningunoSirvio(controles);
            else guardarSinEncendido(controles.get(0));
            return;
        }
        List<Mando> estos = new ArrayList<>(distintos.values()).get(i);
        String cuenta = pantalla.getString(R.string.codigo_de, i + 1, distintos.size());
        AlertDialog este = pantalla.mostrar(new AlertDialog.Builder(pantalla)
                .setTitle(volumen ? R.string.probar_volumen : R.string.probar_encendido)
                .setMessage(pantalla.getString(volumen ? R.string.probar_volumen_detalle : R.string.probar_encendido_detalle) + "\n\n" + cuenta)
                .setNeutralButton(R.string.probar, null)
                .setNegativeButton(R.string.no_reacciono, (d, b) -> probar(tecla, controles, i + 1))
                .setPositiveButton(R.string.reacciono, (d, b) -> {
                    if (volumen) probar(Mando.ENCENDER, estos, 0);
                    else alTerminar.lista(marca, estos.get(0));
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
            else emisor.pulsar(estos.get(0).senal(tecla), true, false);
        });
    }

    /** Alterna para que el volumen quede donde estaba. */
    private void subirYBajar(Mando m, int faltan) {
        if (faltan == 0) return;
        Senal s = m.senal(faltan % 2 == 0 ? Mando.SUBIR : Mando.BAJAR);
        emisor.pulsar(s, false, false);
        interfaz.postDelayed(() -> subirYBajar(m, faltan - 1), CADA_MS);
    }

    private void ningunoSirvio(List<Mando> controles) {
        pantalla.mostrar(new AlertDialog.Builder(pantalla).setTitle(pantalla.getString(R.string.ninguno_titulo, marca))
                .setMessage(R.string.ninguno_detalle)
                .setNeutralButton(R.string.cancelar, null)
                .setNegativeButton(R.string.otra_marca, (d, i) -> elegirMarca())
                .setPositiveButton(R.string.probar_de_nuevo, (d, i) -> probar(Mando.SUBIR, controles, 0)));
    }

    private void guardarSinEncendido(Mando m) {
        pantalla.mostrar(new AlertDialog.Builder(pantalla).setTitle(R.string.sin_encendido_titulo).setMessage(R.string.sin_encendido_detalle)
                .setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.guardar, (d, i) -> alTerminar.lista(marca, m)));
    }
}
