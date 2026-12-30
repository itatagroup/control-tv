package cl.itatagroup.control.infrarrojo;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Los códigos de un control remoto. La clave es el código de tecla de Android, el mismo del {@code android:tag} de los
 * botones. Se escribe {@code 24=SIRC:1:12,25=SIRC:1:13}.
 */
public final class Mando {
    public static final int ENCENDER = 26, SUBIR = 24, BAJAR = 25, ENTRADA = 178, MENU = 82;

    private final Map<Integer, Senal> senales = new TreeMap<>();

    /** @throws IllegalArgumentException si el texto no es válido o no trae ningún botón */
    public static Mando leer(String texto) {
        Mando m = new Mando();
        for (String par : texto.split(",")) {
            int i = par.indexOf('=');
            if (i < 0) throw new IllegalArgumentException(par);
            m.senales.put(Integer.parseInt(par.substring(0, i)), Senal.leer(par.substring(i + 1)));
        }
        return m;
    }

    /** Null si ese control no tiene el botón. */
    public Senal senal(int tecla) {
        return senales.get(tecla);
    }

    /** El mismo control sin ese botón. */
    public Mando sin(int tecla) {
        Mando m = new Mando();
        m.senales.putAll(senales);
        m.senales.remove(tecla);
        return m;
    }

    /** El primero, completado con los botones que solo traen los siguientes. */
    public static Mando juntar(List<Mando> mandos) {
        Mando m = new Mando();
        for (Mando otro : mandos) {
            for (Map.Entry<Integer, Senal> e : otro.senales.entrySet()) {
                // Un código que ya está en otro botón sería un error de alguna de las grabaciones.
                if (!m.senales.containsKey(e.getKey()) && !m.usa(e.getValue(), otro)) m.senales.put(e.getKey(), e.getValue());
            }
        }
        return m;
    }

    private boolean usa(Senal s, Mando de) {
        for (Map.Entry<Integer, Senal> e : senales.entrySet()) {
            Senal suya = de.senales.get(e.getKey());
            if (e.getValue().toString().equals(s.toString()) && (suya == null || !suya.toString().equals(s.toString()))) return true;
        }
        return false;
    }

    @Override public String toString() {
        StringBuilder s = new StringBuilder();
        for (Map.Entry<Integer, Senal> e : senales.entrySet()) {
            if (s.length() > 0) s.append(',');
            s.append(e.getKey()).append('=').append(e.getValue());
        }
        return s.toString();
    }
}
