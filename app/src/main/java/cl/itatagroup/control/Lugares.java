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

import cl.itatagroup.control.infrarrojo.Mando;
import cl.itatagroup.control.protocolo.Identidad;

/** Los lugares (el primero es el que se está usando) y la identidad de este teléfono. */
final class Lugares {
    /** Un equipo con Android TV que se maneja por Wi-Fi. */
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

    /** A quién le hablan los botones, en un lugar con tele y equipo. */
    static final int JUNTOS = 0, TELE = 1, EQUIPO = 2;

    /** Lo que se maneja junto en una pantalla: un equipo por Wi-Fi, una tele por infrarrojo, o los dos. */
    static final class Lugar {
        String nombre;
        /** Null si no hay equipo por Wi-Fi. */
        Tele tele;
        /** Dirección Bluetooth de ese mismo equipo, para cuando no hay Wi-Fi; null si no se agregó. */
        String bt;
        /** Marca y códigos de la tele por infrarrojo; los dos null si no hay. */
        String marca;
        Mando mando;
        /** JUNTOS, TELE o EQUIPO. Solo cuenta si hay los dos. */
        int destino = JUNTOS;
        /** En JUNTOS, de quién es el volumen: TELE, EQUIPO o, con JUNTOS, los dos. */
        int volumen = TELE;
        /** En JUNTOS, qué encienden y apagan: TELE o JUNTOS. Null mientras no se ha preguntado. */
        Integer encendido;

        Lugar(String nombre) {
            this.nombre = nombre;
        }

        void quitarTele() {
            tele = null;
            bt = null;
            olvidarReparto();
        }

        void quitarInfrarrojo() {
            mando = null;
            marca = null;
            olvidarReparto();
        }

        /** Lo elegido valía para esos dos aparatos: con otro se vuelve a preguntar. */
        private void olvidarReparto() {
            destino = JUNTOS;
            volumen = TELE;
            encendido = null;
        }
    }

    private final SharedPreferences datos;
    final List<Lugar> lista = new ArrayList<>();
    private Identidad identidad;

    Lugares(Context c) {
        datos = c.getSharedPreferences("teles", Context.MODE_PRIVATE);
        String guardados = datos.getString("lugares", null);
        if (guardados != null) {
            leer(guardados);
        } else {
            // Hasta la 0.2.3 se guardaba una lista de teles: cada una pasa a ser un lugar.
            for (JSONObject o : objetos(datos.getString("lista", "[]"))) {
                Lugar l = new Lugar(o.optString("nombre"));
                l.tele = tele(o);
                if (l.tele != null) lista.add(l);
            }
            guardar();
        }
    }

    private void leer(String guardados) {
        for (JSONObject o : objetos(guardados)) {
            Lugar l = new Lugar(o.optString("nombre"));
            l.tele = tele(o.optJSONObject("tele"));
            if (l.tele != null && o.has("bt")) l.bt = o.optString("bt");
            if (o.has("mando")) {
                try {
                    l.mando = Mando.leer(o.optString("mando"));
                    l.marca = o.optString("marca");
                } catch (IllegalArgumentException e) {
                    // Códigos ilegibles: queda sin infrarrojo y se vuelve a agregar.
                }
            }
            l.destino = o.optInt("destino", JUNTOS);
            l.volumen = o.optInt("volumen", TELE);
            if (o.has("encendido")) l.encendido = o.optInt("encendido");
            if (l.tele != null || l.mando != null) lista.add(l);
        }
    }

    private static List<JSONObject> objetos(String json) {
        List<JSONObject> r = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) r.add(a.optJSONObject(i));
        } catch (JSONException e) {
            // Sin nada legible se empieza de cero.
        }
        return r;
    }

    private static Tele tele(JSONObject o) {
        if (o == null || o.optString("ip").isEmpty() || o.optString("huella").isEmpty()) return null;
        return new Tele(o.optString("nombre"), o.optString("ip"), o.optString("huella"));
    }

    Lugar actual() {
        return lista.isEmpty() ? null : lista.get(0);
    }

    /** Lo deja como el lugar en uso; si es nuevo, lo agrega. */
    void usar(Lugar l) {
        lista.remove(l);
        lista.add(0, l);
        guardar();
    }

    /**
     * Pone un equipo emparejado en un lugar y lo deja en uso.
     *
     * @param destino        null para un lugar nuevo, salvo que alguno ya tenga ese equipo: entonces se renueva ahí
     * @param huellaAnterior la que tenía si se emparejó de nuevo (restaurado de fábrica cambia de huella), o null
     */
    void ponerTele(Lugar destino, Tele t, String huellaAnterior) {
        Lugar l = destino;
        for (Lugar x : new ArrayList<>(lista)) {
            if (x.tele == null || x == destino) continue;
            boolean misma = x.tele.huella.equals(t.huella) || x.tele.huella.equals(huellaAnterior)
                    || x.tele.nombre.equals(t.nombre) && x.tele.ip.equals(t.ip);
            if (!misma) continue;
            if (l == null) {
                l = x;
                continue;
            }
            // El equipo se muda: no queda en dos lugares, y un lugar sin nada se va.
            if (l.bt == null) l.bt = x.bt;
            x.quitarTele();
            if (x.mando == null) lista.remove(x);
        }
        if (l == null) l = new Lugar(t.nombre);
        l.tele = t;
        usar(l);
    }

    void borrar(Lugar l) {
        lista.remove(l);
        guardar();
    }

    void guardar() {
        JSONArray a = new JSONArray();
        try {
            for (Lugar l : lista) {
                JSONObject o = new JSONObject().put("nombre", l.nombre);
                if (l.tele != null) {
                    o.put("tele", new JSONObject().put("nombre", l.tele.nombre).put("ip", l.tele.ip).put("huella", l.tele.huella));
                }
                if (l.bt != null) o.put("bt", l.bt);
                if (l.mando != null) o.put("marca", l.marca).put("mando", l.mando.toString());
                o.put("destino", l.destino).put("volumen", l.volumen);
                if (l.encendido != null) o.put("encendido", l.encendido);
                a.put(o);
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        datos.edit().putString("lugares", a.toString()).remove("lista").apply();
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
