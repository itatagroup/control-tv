package cl.itatagroup.control.infrarrojo;

import java.io.FileInputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Pruebas del infrarrojo sin teléfono. Uso: node tools/probar.mjs */
public final class Pruebas {
    /** Código, de qué control salió y la señal que ese control emite de verdad, grabada con un Flipper Zero (Flipper-IRDB, CC0). */
    private static final String[][] GRABADAS = {
            {"Kaseikyo:200280:320", "Panasonic_58JX800_Series, Mute", "3554 1678 495 403 468 1248 495 403 497 374 497 375 497 374 497 374 497 375 496 375 496 375 495 377 493 378 492 380 490 1254 489 383 488 383 489 383 488 383 488 383 488 383 489 383 488 383 489 383 488 1255 488 383 488 384 488 383 488 384 487 384 487 384 487 384 488 384 488 384 487 1256 487 384 488 384 487 1256 488 1256 488 384 487 384 487 384 488 1256 487 384 488 384 487 1257 487 1257 487 385 486 1257 487"},
            {"NEC:40:12", "Brandt_B3228HD, Power", "9292 4518 635 522 635 522 635 523 634 523 662 494 664 494 663 1625 661 519 662 1602 660 1626 660 1650 636 1650 636 1651 635 1651 635 522 634 1653 633 524 633 1655 631 526 631 527 630 1657 630 527 630 527 630 527 630 1658 630 527 630 1658 630 1658 630 527 631 1658 629 1658 629 1658 629"},
            {"NECext:C7EA:E817", "RCA_RokuTV_RTR4061-B-CA, Power", "9047 4385 682 474 682 1578 708 476 679 1581 706 477 679 1582 705 1582 705 1582 678 1583 679 1607 679 1582 678 478 679 478 678 477 679 1582 705 1582 679 1583 679 1608 704 1582 705 478 678 1582 705 478 678 478 678 478 679 477 679 478 679 478 678 1582 705 478 678 1583 704 1582 705 1582 679"},
            {"Pioneer:AA:5B", "Pioneer_Kuro_PDP_LX508A, Menu", "8518 4188 579 512 554 1535 581 486 580 1536 580 484 582 1536 580 487 579 1536 580 1536 580 486 580 1537 579 485 581 1537 579 486 580 1536 580 487 579 1536 580 1536 580 486 580 1538 578 1536 580 485 581 1536 580 486 580 485 581 485 581 1537 579 485 581 486 580 1536 580 484 582 1535 581"},
            {"RC5:0:C", "Grundig_2, Power", "970 719 972 718 1822 718 944 747 920 771 921 799 893 802 893 799 893 1644 893 799 1767 770 918"},
            {"RC6:0:2C", "Philips_TV_Universal, Play", "2711 837 482 843 476 406 480 403 1473 1255 477 406 480 403 473 410 476 407 479 403 473 410 476 407 479 403 473 410 889 879 894 433 474 852 478 405 481"},
            {"RCA:F:74", "TCL_UnknownModel1, Vol_dn", "4012 3982 514 1984 519 1979 514 1984 519 1979 514 983 519 980 512 1988 516 982 520 1979 514 1984 519 1978 515 983 519 980 511 987 515 983 519 980 511 1988 516 1982 511 987 515 1983 521 978 514 985 517 981 521 1978 515"},
            {"SIRC:1:75", "Sony_RMT_TX200U, Down", "2467 509 1292 539 660 517 1288 513 687 514 1291 512 1322 482 1321 484 1319 484 716 485 717 482 719 485 716"},
            {"Samsung32:3E:46", "Panasonic_TH-43HS550K, Ok", "4637 4320 681 510 681 1632 681 1632 681 1631 682 1632 681 1659 653 538 652 539 599 592 599 1714 599 1714 599 1714 599 1714 599 1714 599 592 599 592 599 592 599 1714 599 1713 600 591 600 591 600 592 599 1714 599 593 598 1715 622 569 622 569 622 1692 621 1692 621 1692 621 570 621 1673 620"},
    };

    public static void main(String[] a) throws Exception {
        for (String[] g : GRABADAS) {
            int[] real = Arrays.stream(g[2].split(" ")).mapToInt(Integer::parseInt).toArray();
            Senal s = Senal.leer(g[0]);
            ok(parecida(real, s.pulsacion(0, false)) || parecida(real, s.pulsacion(1, false)), g[0] + " es como la de " + g[1]);
        }

        // Sin grabaciones en la base: se comprueba el largo del mensaje y los bits que los distinguen.
        ok(primero(Senal.leer("SIRC15:97:2").pulsacion(0, false)) == 31, "Sony de 15 bits");
        ok(primero(Senal.leer("SIRC20:1A3A:2").pulsacion(0, false)) == 41, "Sony de 20 bits");
        ok(primero(Senal.leer("NEC42:7A:1C").pulsacion(0, false)) == 87, "NEC de 42 bits");
        ok(Senal.leer("RC5:0:C").pulsacion(0, false)[0] == 889 && Senal.leer("RC5X:0:C").pulsacion(0, false)[0] == 1778,
                "RC5 y RC5X difieren en el segundo bit");
        ok(!Arrays.equals(Senal.leer("RC6:0:C").pulsacion(0, false), Senal.leer("RC6:0:C").pulsacion(1, false)), "RC6 marca cada pulsación nueva");
        ok(Arrays.equals(Senal.leer("SIRC:1:15").pulsacion(0, false), Senal.leer("SIRC:1:15").pulsacion(1, false)), "Sony no la marca");

        Senal corta = Senal.leer("R:38000:900.450.560.450.560.450.560.450.560.450.560");
        ok(corta.pulsacion(0, false).length == 23 && corta.pulsacion(0, true).length == 35, "una grabación de un solo mensaje se repite");
        Senal doble = Senal.leer("R:38000:900.450.560.450.560.450.560.9000.900.450.560.450.560.450.560");
        ok(doble.pulsacion(0, true).length == 15, "una con repeticiones va tal cual");

        List<Mando> parecidos = Arrays.asList(Mando.leer("24=SIRC:1:12,26=SIRC:1:15"), Mando.leer("23=SIRC:1:65,24=SIRC:1:12,178=SIRC:1:15"));
        ok(Mando.juntar(parecidos).toString().equals("23=SIRC:1:65,24=SIRC:1:12,26=SIRC:1:15"), "completar sin repetir el encendido en la entrada");
        ok(parecidos.get(0).sin(26).toString().equals("24=SIRC:1:12"), "quitar un botón");

        String texto = "24=SIRC:1:12,25=R:38000:900.450.56,26=SIRC:1:15";
        ok(Mando.leer(texto).toString().equals(texto), "un control se guarda y se lee igual");
        ok(Mando.leer(texto).senal(3) == null, "botón que el control no tiene");
        for (String malo : new String[] {"", "24", "24=X:1:2", "24=SIRC:1", "24=R:38000:0.1.2", "24=R:5:9.9.9", "24=R:38000:1900000.1.1", "a=SIRC:1:1"}) {
            try {
                Mando.leer(malo);
            } catch (IllegalArgumentException e) {
                continue;
            }
            ok(false, "debería rechazar «" + malo + "»");
        }

        int teles = catalogo(a[0], "Sony", "Philips"), barras = catalogo(a[1], "Sony", "Samsung", "JBL");
        ok(teles > 90 && barras > 30, "marcas de los catálogos");
        System.out.println("Pruebas del infrarrojo: todas bien (" + teles + " marcas de teles y " + barras + " de barras de sonido)");
    }

    private static int catalogo(String archivo, String... esperadas) throws Exception {
        Map<String, List<Mando>> catalogo = Catalogo.leer(new FileInputStream(archivo));
        for (String marca : esperadas) ok(catalogo.containsKey(marca), archivo + " sin " + marca);
        for (Map.Entry<String, List<Mando>> marca : catalogo.entrySet()) {
            for (Mando m : marca.getValue()) {
                for (int tecla : new int[] {Mando.ENCENDER, Mando.SUBIR, Mando.BAJAR}) ok(m.senal(tecla) != null, marca.getKey() + " sin " + tecla);
                for (int tecla : new int[] {Mando.SUBIR, Mando.BAJAR, 164, 178}) {
                    Senal otra = m.senal(tecla);
                    ok(otra == null || !otra.toString().equals(m.senal(Mando.ENCENDER).toString()), marca.getKey() + ": " + tecla + " lo apagaría");
                }
                for (int tecla = 0; tecla < 300; tecla++) {
                    if (m.senal(tecla) == null) continue;
                    for (boolean firme : new boolean[] {false, true}) emitible(m.senal(tecla), firme, marca.getKey() + " " + tecla);
                }
            }
        }
        return catalogo.size();
    }

    private static void emitible(Senal s, boolean firme, String de) {
        int[] p = s.pulsacion(1, firme);
        long total = 0;
        for (int us : p) {
            ok(us > 0, de + ": duración no positiva");
            total += us;
        }
        ok(total <= Senal.LARGO_US, de + ": tan largo parece mantener apretado");
        ok(p.length % 2 == 1, de + ": termina en pulso");
    }

    /** Cuántos tramos tiene el primer mensaje, sin las repeticiones. */
    private static int primero(int[] p) {
        int n = 1;
        while (n < p.length && !(n % 2 == 1 && p[n] >= 5000)) n++;
        return n;
    }

    /** El receptor de una tele tolera cerca de un cuarto de diferencia. */
    private static boolean parecida(int[] real, int[] generada) {
        if (primero(generada) != real.length) return false;
        for (int i = 0; i < real.length; i++) if (Math.abs(real[i] - generada[i]) > Math.max(170, generada[i] * 0.22)) return false;
        return true;
    }

    private static void ok(boolean bien, String que) {
        if (!bien) throw new AssertionError(que);
    }
}
