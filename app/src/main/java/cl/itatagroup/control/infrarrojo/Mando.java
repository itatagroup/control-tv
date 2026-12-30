package cl.itatagroup.control.infrarrojo;

import java.util.Map;
import java.util.TreeMap;

/**
 * Los códigos de un control remoto. La clave es el código de tecla de Android, el mismo del {@code android:tag} de los
 * botones. Se escribe {@code 24=SIRC:1:12,25=SIRC:1:13}.
 */
public final class Mando {
    public static final int ENCENDER = 26, SUBIR = 24, BAJAR = 25;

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

    @Override public String toString() {
        StringBuilder s = new StringBuilder();
        for (Map.Entry<Integer, Senal> e : senales.entrySet()) {
            if (s.length() > 0) s.append(',');
            s.append(e.getKey()).append('=').append(e.getValue());
        }
        return s.toString();
    }
}
