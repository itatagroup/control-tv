package cl.itatagroup.control.infrarrojo;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Los controles que vienen con la app ({@code teles.txt} y {@code barras.txt} de {@code res/raw/}, los genera {@code tools/importar-codigos.mjs}):
 * una línea por control, con la marca, un tabulador y sus códigos. Dentro de cada marca, primero los más comunes.
 */
public final class Catalogo {
    private Catalogo() { }

    /** Marca → controles. Cierra la entrada. */
    public static Map<String, List<Mando>> leer(InputStream entrada) throws IOException {
        Map<String, List<Mando>> marcas = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(entrada, StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.isEmpty() || l.startsWith("#")) continue;
                int t = l.indexOf('\t');
                marcas.computeIfAbsent(l.substring(0, t), x -> new ArrayList<>()).add(Mando.leer(l.substring(t + 1)));
            }
        }
        return marcas;
    }
}
