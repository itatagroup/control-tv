package cl.itatagroup.control;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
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

    /** Algo que se maneja: un equipo por Wi-Fi (con {@code tele}) o uno por infrarrojo (con {@code marca} y {@code mando}). */
    static final class Aparato {
        String nombre;
        Tele tele;
        /** Dirección Bluetooth de ese mismo equipo, para cuando no hay Wi-Fi; null si no se agregó. */
        String bt;
        String marca;
        Mando mando;
        /** Por infrarrojo: es una barra de sonido, no una tele. */
        boolean barra;

        private boolean es(Tele t, String huellaAnterior) {
            return tele != null && (tele.huella.equals(t.huella) || tele.huella.equals(huellaAnterior)
                    || tele.nombre.equals(t.nombre) && tele.ip.equals(t.ip));
        }
    }

    /** Los aparatos que se manejan en una misma pantalla, en el orden en que se muestran. */
    static final class Lugar {
        String nombre;
        final List<Aparato> aparatos = new ArrayList<>();
        /** A quién le hablan los botones; null es «Juntos» o, si no se puede, el único. */
        private Aparato elegido;
        /** El reparto de «Juntos»; null mientras no se cambie la propuesta. */
        private Aparato flechas;
        private List<Aparato> volumen, encendido;
        /** Ya se preguntó qué se apaga y enciende en «Juntos». */
        boolean preguntado;

        Lugar(String nombre) {
            this.nombre = nombre;
        }

        /** El primero por Wi-Fi o por infrarrojo, o null. */
        Aparato primero(boolean porWifi) {
            for (Aparato a : aparatos) if ((a.tele != null) == porWifi) return a;
            return null;
        }

        private Aparato barra() {
            for (Aparato a : aparatos) if (a.barra) return a;
            return null;
        }

        private Aparato primeraTele() {
            for (Aparato a : aparatos) if (a.mando != null && !a.barra) return a;
            return null;
        }

        boolean puedeJuntos() {
            return aparatos.size() > 1;
        }

        /** Null es «Juntos». */
        Aparato elegido() {
            return elegido != null || puedeJuntos() || aparatos.isEmpty() ? elegido : aparatos.get(0);
        }

        void elegir(Aparato a) {
            elegido = a;
        }

        /** En «Juntos», quién lleva las flechas y todo lo que no tenga otro dueño. */
        Aparato flechas() {
            return flechas != null ? flechas : primero(true) != null ? primero(true) : primeraTele() != null ? primeraTele() : aparatos.get(0);
        }

        void flechas(Aparato a) {
            flechas = a;
        }

        /** En «Juntos», a quiénes les cambia el volumen. */
        List<Aparato> volumen() {
            return volumen != null ? volumen : Collections.singletonList(barra() != null ? barra() : primeraTele() != null ? primeraTele() : aparatos.get(0));
        }

        void volumen(List<Aparato> cuales) {
            volumen = cuales;
        }

        /** En «Juntos», qué se apaga y enciende. La propuesta trae solo las teles: hay equipos por Wi-Fi que no despiertan solos, y barras que ya se encienden con la tele. */
        List<Aparato> encendido() {
            if (encendido != null) return encendido;
            List<Aparato> r = new ArrayList<>();
            for (Aparato a : aparatos) if (a.mando != null && !a.barra) r.add(a);
            return r;
        }

        void encendido(List<Aparato> cuales) {
            encendido = cuales;
            preguntado = true;
        }

        /** En «Juntos», la tele a la que se le cambian la entrada y los canales: la de las flechas o, si no, la primera que participe. Null si no hay. */
        Aparato tele() {
            if (flechas().mando != null && !flechas().barra) return flechas();
            for (Aparato a : aparatos) if (a.mando != null && !a.barra && juntos().contains(a)) return a;
            return primeraTele();
        }

        /** Los que participan en «Juntos». */
        List<Aparato> juntos() {
            List<Aparato> r = new ArrayList<>();
            if (!aparatos.isEmpty()) for (Aparato a : aparatos) if (a == flechas() || volumen().contains(a) || encendido().contains(a)) r.add(a);
            return r;
        }

        /** El que recibe las flechas ahora. */
        Aparato principal() {
            return elegido() != null ? elegido() : flechas();
        }

        /** Los equipos con los que hay que estar conectado: el que se maneja y los de «Juntos», para volver sin esperar. */
        List<Aparato> porWifi() {
            List<Aparato> r = new ArrayList<>();
            for (Aparato a : aparatos) if (a.tele != null && (a == principal() || juntos().contains(a))) r.add(a);
            return r;
        }

        /** Lo deja elegido, salvo que se complemente con lo que hay: ahí quedan en «Juntos». Una barra de sonido se lleva el volumen. */
        void agregar(Aparato a) {
            a.nombre = libre(a.nombre, nombres(null));
            aparatos.add(a);
            if (encendido != null && a.mando != null && !a.barra) encendido.add(a);
            if (a.barra) volumen = new ArrayList<>(Collections.singletonList(a));
            preguntado = false;
            boolean complementa = barra() != null ? (a.barra || a == primero(true) || a == primeraTele()) && (primero(true) != null || primeraTele() != null)
                    : aparatos.size() == 2 && primero(true) != null && primeraTele() != null;
            elegido = complementa && juntos().contains(a) ? null : a;
        }

        /** Lo que llevaba en «Juntos» vuelve a la propuesta. */
        void quitar(Aparato a) {
            aparatos.remove(a);
            if (elegido == a) elegido = null;
            if (flechas == a) flechas = null;
            if (volumen != null && volumen.remove(a) && volumen.isEmpty()) volumen = null;
            if (encendido != null && encendido.remove(a) && encendido.isEmpty()) {
                encendido = null;
                preguntado = false;
            }
        }

        /** Cambia el orden en que se ven. Las flechas y el volumen de «Juntos», que por omisión dependen de él, quedan fijos. */
        void adelantar(Aparato a) {
            int i = aparatos.indexOf(a);
            if (i < 1) return;
            flechas = flechas();
            volumen = new ArrayList<>(volumen());
            Collections.swap(aparatos, i, i - 1);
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
            JSONObject juntos = o.optJSONObject("juntos");
            if (aparatos != null) {
                // Por su lugar en lo guardado: si alguno es ilegible, los demás no se corren.
                List<Aparato> leidos = new ArrayList<>();
                for (int i = 0; i < aparatos.length(); i++) {
                    JSONObject x = aparatos.optJSONObject(i);
                    Aparato a = x == null ? null : x.has("mando") ? tele(x) : equipo(x);
                    leidos.add(a);
                    if (a == null) continue;
                    a.nombre = x.optString("nombre");
                    l.aparatos.add(a);
                }
                l.elegido = en(leidos, o.optInt("elegido", -1));
                if (juntos != null) {
                    l.flechas = en(leidos, juntos.optInt("flechas", -1));
                    l.volumen = varios(leidos, juntos.optJSONArray("volumen"));
                    l.encendido = varios(leidos, juntos.optJSONArray("encendido"));
                    l.preguntado = juntos.optBoolean("preguntado") && l.encendido != null;
                }
            } else { // 0.3.0: a lo más una tele por infrarrojo y un equipo por Wi-Fi
                Aparato tele = o.has("mando") ? tele(o) : null, equipo = equipo(o);
                if (tele != null) l.aparatos.add(tele);
                if (equipo != null) {
                    equipo.nombre = libre(equipo.nombre, l.nombres(null));
                    l.aparatos.add(equipo);
                }
                int destino = o.optInt("destino", 0);
                l.elegido = destino == 1 ? tele : destino == 2 ? equipo : null;
            }
            if (juntos == null) repartoAntiguo(l, o);
            if (!l.aparatos.isEmpty()) lista.add(l);
        }
    }

    /** Hasta la 0.4.0 «Juntos» era siempre la primera tele y el primer equipo: 0, los dos; 1, la tele; 2, el equipo. */
    private static void repartoAntiguo(Lugar l, JSONObject o) {
        Aparato tele = l.primero(false), equipo = l.primero(true);
        if (tele == null || equipo == null) { // no había «Juntos»: null era el primero
            if (l.elegido == null && !l.aparatos.isEmpty()) l.elegido = l.aparatos.get(0);
            return;
        }
        List<Aparato> losDos = Arrays.asList(tele, equipo);
        int volumen = o.optInt("volumen", 1);
        if (volumen != 1) l.volumen = new ArrayList<>(volumen == 0 ? losDos : Collections.singletonList(equipo));
        if (o.has("encendido")) l.encendido(new ArrayList<>(o.optInt("encendido") == 0 ? losDos : Collections.singletonList(tele)));
    }

    private static Aparato en(List<Aparato> leidos, int i) {
        return i < 0 || i >= leidos.size() ? null : leidos.get(i);
    }

    /** Null si no queda ninguno. */
    private static List<Aparato> varios(List<Aparato> leidos, JSONArray cuales) {
        List<Aparato> r = new ArrayList<>();
        for (int i = 0; cuales != null && i < cuales.length(); i++) {
            Aparato a = en(leidos, cuales.optInt(i, -1));
            if (a != null && !r.contains(a)) r.add(a);
        }
        return r.isEmpty() ? null : r;
    }

    private static JSONArray indices(Lugar l, List<Aparato> cuales) {
        JSONArray r = new JSONArray();
        for (Aparato a : cuales) r.put(l.aparatos.indexOf(a));
        return r;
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
        a.barra = o.optBoolean("barra");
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
        } else if (huellaAnterior == null && donde.principal() != a) donde.elegir(a); // lo acaban de agregar, aunque ya estuviera
        // Agregado a mano solo se sabe la IP: el nombre con que ya se lo encontraba en la red sirve más.
        a.tele = t.nombre.equals(t.ip) ? new Tele(a.tele.nombre, t.ip, t.huella) : t;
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
                    if (x.mando != null) j.put("marca", x.marca).put("mando", x.mando.toString()).put("barra", x.barra);
                    else j.put("tele", new JSONObject().put("nombre", x.tele.nombre).put("ip", x.tele.ip).put("huella", x.tele.huella));
                    if (x.bt != null) j.put("bt", x.bt);
                    aparatos.put(j);
                }
                JSONObject juntos = new JSONObject().put("flechas", l.aparatos.indexOf(l.flechas)).put("preguntado", l.preguntado);
                if (l.volumen != null) juntos.put("volumen", indices(l, l.volumen));
                if (l.encendido != null) juntos.put("encendido", indices(l, l.encendido));
                o.put("aparatos", aparatos).put("elegido", l.aparatos.indexOf(l.elegido)).put("juntos", juntos);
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
