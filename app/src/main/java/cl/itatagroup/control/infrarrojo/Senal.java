package cl.itatagroup.control.infrarrojo;

import java.util.Arrays;
import java.util.Locale;

/**
 * Un código infrarrojo: protocolo, dirección y orden, o la señal grabada tal cual. Se escribe
 * {@code SIRC:1:12} (hexadecimal) o {@code R:38000:9000.4500.560} (frecuencia y duraciones en microsegundos).
 */
public final class Senal {
    /** Android no emite patrones de 2 segundos o más. */
    static final int TOPE_US = 1_900_000;
    /** Lo más que dura una pulsación, salvo que un solo mensaje ya sea más largo. */
    static final int LARGO_US = 400_000;
    /** Silencio que separa dos mensajes; dentro de uno no hay ninguno tan largo (el mayor del catálogo es de 5 ms). */
    static final int PAUSA_US = 6000;

    private final String protocolo;
    private final int direccion, orden;
    /** Solo en las grabadas; si no, null. */
    private final int[] grabada;
    public final int frecuencia;

    private Senal(String protocolo, int direccion, int orden, int[] grabada, int frecuencia) {
        this.protocolo = protocolo;
        this.direccion = direccion;
        this.orden = orden;
        this.grabada = grabada;
        this.frecuencia = frecuencia;
    }

    /** @throws IllegalArgumentException si el texto no es un código válido */
    public static Senal leer(String texto) {
        String[] p = texto.split(":");
        if (p.length != 3) throw new IllegalArgumentException(texto);
        if (p[0].equals("R")) {
            String[] d = p[2].split("\\.");
            int[] us = new int[d.length];
            long total = 0;
            for (int i = 0; i < d.length; i++) {
                us[i] = Integer.parseInt(d[i]);
                if (us[i] <= 0) throw new IllegalArgumentException(texto);
                total += us[i];
            }
            int hz = Integer.parseInt(p[1]);
            if (total > TOPE_US || hz < 20000 || hz > 60000) throw new IllegalArgumentException(texto);
            return new Senal("R", 0, 0, us, hz);
        }
        return new Senal(p[0], Integer.parseInt(p[1], 16), Integer.parseInt(p[2], 16), null, frecuenciaDe(p[0]));
    }

    private static int frecuenciaDe(String protocolo) {
        switch (protocolo) {
            case "RC5":
            case "RC5X":
            case "RC6":
                return 36000;
            case "SIRC":
            case "SIRC15":
            case "SIRC20":
            case "Pioneer":
                return 40000;
            case "NEC":
            case "NECext":
            case "NEC42":
            case "Samsung32":
            case "Kaseikyo":
            case "RCA":
                return 38000;
            default:
                throw new IllegalArgumentException(protocolo);
        }
    }

    @Override public String toString() {
        if (grabada == null) return String.format(Locale.ROOT, "%s:%X:%X", protocolo, direccion, orden);
        StringBuilder s = new StringBuilder("R:").append(frecuencia).append(':').append(grabada[0]);
        for (int i = 1; i < grabada.length; i++) s.append('.').append(grabada[i]);
        return s.toString();
    }

    /**
     * Lo que se emite para una pulsación: encendido y apagado alternados, en microsegundos, empezando por encendido.
     *
     * @param vuelta en RC5 y RC6 la tele distingue una pulsación nueva de una repetida por un bit que cambia: pasar un número
     *               que aumente en cada pulsación
     * @param firme  repite el mensaje más veces, para el encendido. Con 360 ms una Sony ya lo tomó como
     *               mantener apretado (30/12/2026): por eso son pocas
     */
    public int[] pulsacion(int vuelta, boolean firme) {
        if (grabada != null && traeRepeticion()) return grabada.clone();
        Trazo t = new Trazo();
        // NEC no repite el mensaje: mientras se aprieta manda una señal corta que dice «sigue».
        boolean nec = protocolo.startsWith("NEC");
        boolean sony = protocolo.startsWith("SIRC");
        int veces = firme ? (sony ? 5 : 3) : sony ? 4 : 2;
        for (int i = 0; i < veces; i++) {
            int desde = t.total;
            if (nec && i > 0) t.mas(9000).menos(2250).mas(560);
            else mensaje(t, vuelta);
            int largo = t.total - desde, pausa = Math.max(PAUSA_US, periodo() - largo);
            if (i == veces - 1 || t.total + pausa + largo > LARGO_US) break;
            t.menos(pausa);
        }
        return t.listo();
    }

    private boolean traeRepeticion() {
        for (int i = 7; i < grabada.length; i += 2) if (grabada[i] >= PAUSA_US) return true;
        return false;
    }

    /** De comienzo a comienzo de cada repetición. */
    private int periodo() {
        switch (protocolo) {
            case "SIRC":
            case "SIRC15":
            case "SIRC20":
                return 45000;
            case "Kaseikyo":
                return 130000;
            case "RCA":
                return 64000;
            case "Pioneer":
                return 90000;
            default:
                return 110000;
        }
    }

    private void mensaje(Trazo t, int vuelta) {
        int o = orden;
        switch (protocolo) {
            case "NEC":
                t.mas(9000).menos(4500);
                distancia(t, byteYNegado(direccion) | (long) byteYNegado(o) << 16, 32, 560, 560, 1690);
                break;
            case "NECext":
                t.mas(9000).menos(4500);
                distancia(t, direccion & 0xFFFF | (long) (o & 0xFFFF) << 16, 32, 560, 560, 1690);
                break;
            case "NEC42":
                t.mas(9000).menos(4500);
                distancia(t, direccion & 0x1FFF | (long) (~direccion & 0x1FFF) << 13 | (long) byteYNegado(o) << 26, 42, 560, 560, 1690);
                break;
            case "Pioneer":
                t.mas(8500).menos(4225);
                distancia(t, byteYNegado(direccion) | (long) byteYNegado(o) << 16, 32, 500, 500, 1500);
                break;
            case "Samsung32":
                t.mas(4500).menos(4500);
                distancia(t, direccion & 0xFF | (direccion & 0xFF) << 8 | (long) byteYNegado(o) << 16, 32, 550, 550, 1650);
                break;
            case "RCA":
                t.mas(4000).menos(4000);
                distancia(t, direccion & 0xF | (o & 0xFF) << 4 | (~direccion & 0xF) << 12 | (long) (~o & 0xFF) << 16, 24, 500, 1000, 2000);
                break;
            case "Kaseikyo":
                t.mas(3456).menos(1728);
                distancia(t, kaseikyo(), 48, 432, 432, 1296);
                break;
            case "SIRC":
                sony(t, 5);
                break;
            case "SIRC15":
                sony(t, 8);
                break;
            case "SIRC20":
                sony(t, 13);
                break;
            case "RC5":
            case "RC5X":
                manchester(t, true, 1, 1, 889);
                manchester(t, true, protocolo.equals("RC5X") ? 0 : 1, 1, 889); // en RC5X es el séptimo bit de la orden, al revés
                manchester(t, true, vuelta & 1, 1, 889);
                manchester(t, true, direccion, 5, 889);
                manchester(t, true, o, 6, 889);
                break;
            case "RC6":
                t.mas(2664).menos(888);
                manchester(t, false, 8, 4, 444); // comienzo y modo 0
                manchester(t, false, vuelta & 1, 1, 888);
                manchester(t, false, direccion, 8, 444);
                manchester(t, false, o, 8, 444);
                break;
            case "R":
                for (int i = 0; i < grabada.length; i++) {
                    if (i % 2 == 0) t.mas(grabada[i]);
                    else t.menos(grabada[i]);
                }
                break;
            default:
                throw new IllegalStateException(protocolo);
        }
    }

    private static int byteYNegado(int b) {
        return b & 0xFF | (~b & 0xFF) << 8;
    }

    /** La dirección trae, de menor a mayor: género 2 y 1 (4 bits cada uno), fabricante (16) e id (2). La orden, 10 bits. */
    private long kaseikyo() {
        int fabricante = direccion >> 8 & 0xFFFF, genero1 = direccion >> 4 & 0xF, genero2 = direccion & 0xF, id = direccion >> 24 & 3;
        int p = (fabricante ^ fabricante >> 8) & 0xFF;
        int b2 = (p ^ p >> 4) & 0xF | genero1 << 4;
        int b3 = genero2 | (orden & 0xF) << 4;
        int b4 = id << 6 | orden >> 4 & 0x3F;
        return fabricante | (long) b2 << 16 | (long) b3 << 24 | (long) b4 << 32 | (long) (b2 ^ b3 ^ b4) << 40;
    }

    /** Pulsos iguales; el silencio que sigue dice si es 0 o 1. Del bit menor al mayor, y un pulso que cierra. */
    private static void distancia(Trazo t, long bits, int cuantos, int pulso, int cero, int uno) {
        for (int i = 0; i < cuantos; i++) t.mas(pulso).menos((bits >> i & 1) == 1 ? uno : cero);
        t.mas(pulso);
    }

    /** Sony: silencios iguales; el largo del pulso dice si es 0 o 1. */
    private void sony(Trazo t, int bitsDireccion) {
        t.mas(2400);
        int bits = orden & 0x7F | direccion << 7;
        for (int i = 0; i < 7 + bitsDireccion; i++) t.menos(600).mas((bits >> i & 1) == 1 ? 1200 : 600);
    }

    /** Del bit mayor al menor. En RC5 el 1 es silencio y pulso; en RC6, pulso y silencio. */
    private static void manchester(Trazo t, boolean rc5, int bits, int cuantos, int mitad) {
        for (int i = cuantos - 1; i >= 0; i--) {
            boolean pulsoPrimero = (bits >> i & 1) == 1 != rc5;
            if (pulsoPrimero) t.mas(mitad).menos(mitad);
            else t.menos(mitad).mas(mitad);
        }
    }

    /** Junta los tramos seguidos del mismo tipo, y descarta el silencio con que empiece o termine. */
    private static final class Trazo {
        private int[] us = new int[64];
        private int n;
        private int total;

        Trazo mas(int d) {
            return poner(d, 0);
        }

        Trazo menos(int d) {
            return n == 0 ? this : poner(d, 1);
        }

        private Trazo poner(int d, int tipo) {
            total += d;
            if (n > 0 && (n - 1) % 2 == tipo) {
                us[n - 1] += d;
                return this;
            }
            if (n == us.length) us = Arrays.copyOf(us, n * 2);
            us[n++] = d;
            return this;
        }

        int[] listo() {
            return Arrays.copyOf(us, n % 2 == 0 ? n - 1 : n);
        }
    }
}
