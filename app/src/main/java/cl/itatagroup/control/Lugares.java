package cl.itatagroup.control;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;

import cl.itatagroup.control.protocolo.Identidad;

/** Teles emparejadas (la primera es la que se está usando) y la identidad de este teléfono. */
final class Teles {
    static final class Tele {
        final String nombre;
        String ip;
        /** Null mientras no está emparejada. */
        final String huella;

        Tele(String nombre, String ip, String huella) {
            this.nombre = nombre;
            this.ip = ip;
            this.huella = huella;
        }
    }

    private final SharedPreferences datos;
    final List<Tele> lista = new ArrayList<>();
    private Identidad identidad;

    Teles(Context c) {
        datos = c.getSharedPreferences("teles", Context.MODE_PRIVATE);
        try {
            JSONArray a = new JSONArray(datos.getString("lista", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                lista.add(new Tele(o.getString("nombre"), o.getString("ip"), o.getString("huella")));
            }
        } catch (JSONException e) {
            lista.clear();
        }
    }

    Tele actual() {
        return lista.isEmpty() ? null : lista.get(0);
    }

    /**
     * Una tele recién emparejada. Si fue restaurada de fábrica cambia de huella: reemplaza a la del mismo nombre e IP, y a
     * la que tenía {@code huellaAnterior} (null si es nueva).
     */
    void agregar(Tele t, String huellaAnterior) {
        lista.removeIf(x -> x.huella.equals(huellaAnterior) || x.nombre.equals(t.nombre) && x.ip.equals(t.ip));
        usar(t);
    }

    /** La deja como la tele en uso. */
    void usar(Tele t) {
        lista.removeIf(x -> x.huella.equals(t.huella));
        lista.add(0, t);
        guardar();
    }

    void olvidar(Tele t) {
        lista.remove(t);
        guardar();
    }

    void guardar() {
        JSONArray a = new JSONArray();
        try {
            for (Tele t : lista) {
                a.put(new JSONObject().put("nombre", t.nombre).put("ip", t.ip).put("huella", t.huella));
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        datos.edit().putString("lista", a.toString()).apply();
    }

    /** Crear la clave tarda: llamar fuera del hilo de la interfaz. */
    synchronized Identidad identidad() throws GeneralSecurityException {
        if (identidad != null) return identidad;
        String clave = datos.getString("clave", null), certificado = datos.getString("certificado", null);
        if (clave != null && certificado != null) {
            identidad = Identidad.leer(Base64.decode(clave, 0), Base64.decode(certificado, 0));
        } else {
            identidad = Identidad.crear();
            datos.edit()
                    .putString("clave", Base64.encodeToString(identidad.clave.getEncoded(), Base64.NO_WRAP))
                    .putString("certificado", Base64.encodeToString(identidad.certificado.getEncoded(), Base64.NO_WRAP))
                    .apply();
        }
        return identidad;
    }
}
