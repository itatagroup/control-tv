package cl.itatagroup.control;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import cl.itatagroup.control.infrarrojo.Mando;
import cl.itatagroup.control.protocolo.Identidad;

/** Los lugares (el primero es el que se está usando) y la identidad de este teléfono. */
final class Lugares {
    /** Cómo encontrar y reconocer un equipo con Android TV en el Wi-Fi. */
    static final class Tele {
        /** El que anuncia en la red: sirve para encontrarlo cuando cambia de IP. No es el que se muestra. */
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

    /** Algo que se maneja: un equipo por Wi-Fi (con {@code tele}) o una tele por infrarrojo (con {@code marca} y {@code mando}). */
    static final class Aparato {
        String nombre;
        Tele tele;
        /** Dirección Bluetooth de ese mismo equipo, para cuando no hay Wi-Fi; null si no se agregó. */
        String bt;
        String marca;
        Mando mando;

        private boolean es(Tele t, String huellaAnterior) {
            return tele != null && (tele.huella.equals(t.huella) || tele.huella.equals(huellaAnterior)
                    || tele.nombre.equals(t.nombre) && tele.ip.equals(t.ip));
        }
    }

    /** De quién es el volumen, o el encendido, en «Juntos». */
    static final int JUNTOS = 0, TELE = 1, EQUIPO = 2;

    /** Los aparatos que se manejan en una misma pantalla, en el orden en que se muestran. */
    static final class Lugar {
        String nombre;
        final List<Aparato> aparatos = new ArrayList<>();
        /** A quién le hablan los botones; null es «Juntos» o, si no se puede, el primero. */
        private Aparato elegido;
        /** En «Juntos»: TELE, EQUIPO o JUNTOS. */
        int volumen = TELE;
        /** En «Juntos», qué encienden y apagan: TELE o JUNTOS. Null mientras no se ha preguntado. */
        Integer encendido;

        Lugar(String nombre) {
            this.nombre = nombre;
        }

        /** El primero por Wi-Fi o por infrarrojo, o null. Son los dos que combina «Juntos». */
        Aparato primero(boolean porWifi) {
            for (Aparato a : aparatos) if ((a.tele != null) == porWifi) return a;
            return null;
        }

        boolean puedeJuntos() {
            return primero(true) != null && primero(false) != null;
        }

        /** Null es «Juntos». */
        Aparato elegido() {
            return elegido != null || puedeJuntos() || aparatos.isEmpty() ? elegido : aparatos.get(0);
        }

        void elegir(Aparato a) {
            elegido = a;
        }

        /** La tele por infrarrojo a la que le hablan los botones, o null si no le hablan a ninguna. */
        Aparato infrarrojo() {
            Aparato a = elegido();
            return a == null ? primero(false) : a.mando != null ? a : null;
        }

        /** El equipo por Wi-Fi al que le hablan los botones, o null si no le hablan a ninguno. */
        Aparato wifi() {
            Aparato a = elegido();
            return a == null ? primero(true) : a.tele != null ? a : null;
        }

        /** Lo deja elegido, salvo que sea el segundo y con el otro se pueda «Juntos». */
        void agregar(Aparato a) {
            a.nombre = libre(a.nombre, nombres(null));
            cambiar(() -> aparatos.add(a));
            elegido = aparatos.size() == 2 && puedeJuntos() ? null : a;
        }

        void quitar(Aparato a) {
            cambiar(() -> aparatos.remove(a));
            if (elegido == a) elegido = null;
        }

        void adelantar(Aparato a) {
            int i = aparatos.indexOf(a);
            if (i > 0) cambiar(() -> Collections.swap(aparatos, i, i - 1));
        }

        /** Lo que se eligió para «Juntos» valía para esos dos: con otros se parte de nuevo. */
        private void cambiar(Runnable cambio) {
            Aparato tele = primero(false), equipo = primero(true);
            cambio.run();
            if (tele == primero(false) && equipo == primero(true)) return;
            volumen = TELE;
            encendido = null;
        }

        List<String> nombres(Aparato menos) {
            List<String> r = new ArrayList<>();
            for (Aparato a : aparatos) if (a != menos) r.add(a.nombre);
            return r;
        }
    }

    /** El nombre, con número si ya está usado. */
    static String libre(String nombre, List<String> usados) {
        String n = nombre;
        for (int i = 2; usados.contains(n); i++) n = nombre + " " + i;
        return n;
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
                Aparato a = new Aparato();
                a.tele = red(o);
                if (a.tele == null) continue;
                a.nombre = l.nombre;
                l.aparatos.add(a);
                lista.add(l);
            }
            guardar();
        }
    }

    private void leer(String guardados) {
        for (JSONObject o : objetos(guardados)) {
            Lugar l = new Lugar(o.optString("nombre"));
            JSONArray aparatos = o.optJSONArray("aparatos");
            if (aparatos != null) {
                int elegido = o.optInt("elegido", -1);
                for (int i = 0; i < aparatos.length(); i++) {
                    JSONObject x = aparatos.optJSONObject(i);
                    Aparato a = x == null ? null : x.has("mando") ? tele(x) : equipo(x);
                    if (a == null) continue;
                    a.nombre = x.optString("nombre");
                    l.aparatos.add(a);
                    if (i == elegido) l.elegido = a;
                }
            } else { // 0.3.0: a lo más una tele por infrarrojo y un equipo por Wi-Fi
                Aparato tele = o.has("mando") ? tele(o) : null, equipo = equipo(o);
                if (tele != null) l.aparatos.add(tele);
                if (equipo != null) {
                    equipo.nombre = libre(equipo.nombre, l.nombres(null));
                    l.aparatos.add(equipo);
                }
                int destino = o.optInt("destino", JUNTOS);
                l.elegido = destino == TELE ? tele : destino == EQUIPO ? equipo : null;
            }
            l.volumen = o.optInt("volumen", TELE);
            if (o.has("encendido")) l.encendido = o.optInt("encendido");
            if (!l.aparatos.isEmpty()) lista.add(l);
        }
    }

    /** Null si los códigos son ilegibles: se vuelve a agregar. */
    private static Aparato tele(JSONObject o) {
        Aparato a = new Aparato();
        try {
            a.mando = Mando.leer(o.optString("mando"));
        } catch (IllegalArgumentException e) {
            return null;
        }
        a.nombre = a.marca = o.optString("marca");
        return a;
    }

    /** Null si no hay un equipo emparejado. */
    private static Aparato equipo(JSONObject o) {
        Aparato a = new Aparato();
        a.tele = red(o.optJSONObject("tele"));
        if (a.tele == null) return null;
        a.nombre = a.tele.nombre;
        if (o.has("bt")) a.bt = o.optString("bt");
        return a;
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

    private static Tele red(JSONObject o) {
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
        lista.removeIf(x -> x.aparatos.isEmpty()); // se le mudó o quitó lo último
        guardar();
    }

    /**
     * Pone un equipo emparejado en un lugar y deja ese lugar en uso. Si ya estaba, se renueva; si estaba en otro lugar, se muda.
     *
     * @param destino        null para dejarlo donde esté o, si es nuevo, en un lugar nuevo
     * @param huellaAnterior la que tenía si se emparejó de nuevo (restaurado de fábrica cambia de huella), o null
     */
    Aparato ponerTele(Lugar destino, Tele t, String huellaAnterior) {
        Aparato a = null;
        Lugar donde = null;
        for (Lugar l : lista) {
            for (Aparato x : new ArrayList<>(l.aparatos)) {
                if (!x.es(t, huellaAnterior)) continue;
                if (a == null) {
                    a = x;
                    donde = l;
                } else l.quitar(x); // no queda dos veces
            }
        }
        if (a == null) {
            a = new Aparato();
            a.nombre = t.nombre;
            a.tele = t;
            donde = destino == null ? new Lugar(t.nombre) : destino;
            donde.agregar(a);
        }
        // Agregado a mano solo se sabe la IP: el nombre con que ya se lo encontraba en la red sirve más.
        a.tele = t.nombre.equals(t.ip) ? new Tele(a.tele.nombre, t.ip, t.huella) : t;
        if (huellaAnterior == null && donde.wifi() != a) donde.elegir(a); // lo acaban de agregar, aunque ya estuviera
        if (destino == null || destino == donde) usar(donde);
        else mover(a, donde, destino);
        return a;
    }

    void mover(Aparato a, Lugar desde, Lugar hacia) {
        desde.quitar(a);
        hacia.agregar(a);
        usar(hacia);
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
                JSONArray aparatos = new JSONArray();
                for (Aparato x : l.aparatos) {
                    JSONObject j = new JSONObject().put("nombre", x.nombre);
                    if (x.mando != null) j.put("marca", x.marca).put("mando", x.mando.toString());
                    else j.put("tele", new JSONObject().put("nombre", x.tele.nombre).put("ip", x.tele.ip).put("huella", x.tele.huella));
                    if (x.bt != null) j.put("bt", x.bt);
                    aparatos.put(j);
                }
                o.put("aparatos", aparatos).put("elegido", l.aparatos.indexOf(l.elegido)).put("volumen", l.volumen);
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
