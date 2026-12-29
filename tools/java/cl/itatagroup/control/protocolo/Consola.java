package cl.itatagroup.control.protocolo;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Control desde el PC, para probar contra una tele real. Uso: node tools/probar.mjs consola IP carpeta */
public final class Consola {
    public static void main(String[] a) throws Exception {
        String ip = a[0];
        Path dir = Files.createDirectories(Paths.get(a[1]));
        Path clave = dir.resolve("clave"), cert = dir.resolve("cert"), huella = dir.resolve(ip + ".huella");
        if (!Files.exists(cert)) {
            Identidad nueva = Identidad.crear();
            Files.write(clave, nueva.clave.getEncoded());
            Files.write(cert, nueva.certificado.getEncoded());
        }
        Identidad yo = Identidad.leer(Files.readAllBytes(clave), Files.readAllBytes(cert));
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        if (!Files.exists(huella)) {
            try (Emparejador e = new Emparejador(yo)) {
                e.pedirCodigo(ip, "PC de pruebas");
                System.out.println(java.time.LocalTime.now() + " " + "CODIGO?");
                Files.write(huella, e.confirmar(in.readLine().trim()).getBytes());
                System.out.println(java.time.LocalTime.now() + " " + "EMPAREJADA");
            }
        }
        java.util.concurrent.CountDownLatch lista = new java.util.concurrent.CountDownLatch(1);
        Conexion c = new Conexion(yo, ip, new String(Files.readAllBytes(huella)), new Conexion.Oyente() {
            @Override public void lista() { System.out.println(java.time.LocalTime.now() + " " + "LISTA"); lista.countDown(); }
            @Override public void encendida(boolean si) { System.out.println(java.time.LocalTime.now() + " " + "ENCENDIDA " + si); }
            @Override public void volumen(int n, int m, boolean s) { System.out.println(java.time.LocalTime.now() + " " + "VOLUMEN " + n + "/" + m + " " + s); }
            @Override public void caida(boolean p, String d) { System.out.println(java.time.LocalTime.now() + " " + "CAIDA sinPermiso=" + p + " " + d); }
        });
        c.abrir();
        lista.await(8, java.util.concurrent.TimeUnit.SECONDS);
        // Órdenes: "t 19" tecla, "l 23" larga, "x texto", "e enlace", "d 500" espera
        for (String o; (o = in.readLine()) != null; ) {
            String v = o.length() > 2 ? o.substring(2) : "";
            switch (o.isEmpty() ? ' ' : o.charAt(0)) {
                case 't': c.tecla(Integer.parseInt(v), Conexion.CORTA); break;
                case 'l':
                    c.tecla(Integer.parseInt(v), Conexion.INICIO_LARGA);
                    Thread.sleep(1000);
                    c.tecla(Integer.parseInt(v), Conexion.FIN_LARGA);
                    break;
                case 'x': c.texto(v); break;
                case 'e': c.abrirEnlace(v); break;
                case 'd': Thread.sleep(Long.parseLong(v)); break;
                default: break;
            }
        }
        c.cerrar();
    }
}
