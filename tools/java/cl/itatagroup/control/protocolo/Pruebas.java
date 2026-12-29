package cl.itatagroup.control.protocolo;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;

/** Pruebas del protocolo sin tele. Uso: node tools/probar.mjs */
public final class Pruebas {
    public static void main(String[] a) throws Exception {
        byte[] m = new Proto().entero(1, 300).texto(2, "ñandú").entero(3, 0).conLargo();
        byte[] cuerpo = Proto.leerMensaje(new ByteArrayInputStream(m));
        Proto.Lector l = new Proto.Lector(cuerpo);
        ok(l.siguiente() && l.campo == 1 && l.entero == 300, "entero de dos bytes");
        ok(l.siguiente() && l.campo == 2 && new String(l.bytes, "UTF-8").equals("ñandú"), "texto con tildes");
        ok(l.siguiente() && l.campo == 3 && l.entero == 0 && !l.siguiente(), "cero y fin");
        ok(Arrays.equals(new Proto().entero(1, 150).listo(), new byte[] {8, (byte) 0x96, 1}), "ejemplo de la documentación");
        falla(() -> Proto.leerMensaje(new ByteArrayInputStream(new byte[] {5, 1})), "mensaje cortado");
        falla(() -> Proto.leerMensaje(new ByteArrayInputStream(new byte[] {-1, -1, -1, -1, -1, 1})), "largo absurdo");
        falla(() -> new Proto.Lector(new byte[] {0x12, 9, 1}).siguiente(), "campo que se pasa del mensaje");

        Identidad telefono = Identidad.crear(), tele = Identidad.crear();
        telefono.certificado.verify(telefono.certificado.getPublicKey());
        telefono.certificado.checkValidity();
        Identidad releida = Identidad.leer(telefono.clave.getEncoded(), telefono.certificado.getEncoded());
        ok(Identidad.huella(releida.certificado).equals(Identidad.huella(telefono.certificado)), "la identidad se guarda y se lee");
        ok(!Identidad.huella(tele.certificado).equals(Identidad.huella(telefono.certificado)), "huellas distintas");

        RSAPublicKey k1 = (RSAPublicKey) telefono.certificado.getPublicKey(), k2 = (RSAPublicKey) tele.certificado.getPublicKey();
        int aceptados = 0;
        for (int i = 0; i < 256; i++) {
            try {
                ok(Emparejador.secreto(k1, k2, String.format("%02xBEEF", i))[0] == (byte) i, "control del código");
                aceptados++;
            } catch (Emparejador.CodigoIncorrecto e) { /* esperado en 255 de 256 */ }
        }
        ok(aceptados == 1, "solo un byte de control sirve");
        try {
            Emparejador.secreto(k1, k2, "12G");
            ok(false, "código mal escrito");
        } catch (Emparejador.CodigoIncorrecto e) { /* esperado */ }
        ok(Conexion.esPorCertificado(new IOException("x", new java.security.cert.CertificateException("otra tele"))), "huella distinta");
        ok(Conexion.esPorCertificado(new IOException("SSLV3_ALERT_CERTIFICATE_UNKNOWN")), "la tele rechaza el certificado");
        ok(!Conexion.esPorCertificado(new IOException("Connection reset by peer")), "un corte no es falta de permiso");

        ok(!telefono.certificado.getSubjectX500Principal().equals(tele.certificado.getSubjectX500Principal()), "nombres distintos");

        Plazo quieta = new Plazo(0);
        ok(!quieta.vencido(15999) && quieta.vencido(16000), "sin latidos ni botones vence a los 16 s");
        Plazo apretando = new Plazo(0);
        for (long t = 0; t <= 60000; t += 7000) {
            apretando.enviado(t);
            ok(!apretando.vencido(t + 6999), "apretar seguido no es una caída");
        }
        ok(!new Plazo(0).dudoso(19999) && apretando.dudoso(20000), "apretar no quita la duda");
        apretando.llego(60000);
        ok(!apretando.dudoso(79999) && !apretando.vencido(75999), "lo recibido renueva los dos plazos");
        System.out.println("Pruebas del protocolo: todas bien");
    }

    private interface Accion { void correr() throws Exception; }

    private static void falla(Accion a, String que) throws Exception {
        try { a.correr(); } catch (IOException e) { return; }
        ok(false, que);
    }

    private static void ok(boolean bien, String que) {
        if (!bien) throw new AssertionError(que);
    }
}
