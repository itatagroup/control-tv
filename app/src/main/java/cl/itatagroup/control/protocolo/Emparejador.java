package cl.itatagroup.control.protocolo;

import java.io.Closeable;
import java.io.IOException;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;

import javax.net.ssl.SSLSocket;

/**
 * Emparejamiento (puerto 6467). {@link #pedirCodigo} hace que la tele muestre seis caracteres y
 * {@link #confirmar} los devuelve mezclados con las claves de ambos. Bloquea: nunca en el hilo de la interfaz.
 */
public final class Emparejador implements Closeable {
    static final int PUERTO = 6467;

    private static final int PEDIDO = 10, PEDIDO_OK = 11, OPCIONES = 20, CONFIGURACION = 30, CONFIGURACION_OK = 31,
            SECRETO = 40, SECRETO_OK = 41;

    /** El código no corresponde: se puede volver a escribir sin empezar de nuevo. */
    public static final class CodigoIncorrecto extends Exception { }

    private final Identidad identidad;
    private SSLSocket socket;
    private boolean cerrado;

    public Emparejador(Identidad identidad) {
        this.identidad = identidad;
    }

    public void pedirCodigo(String host, String nombreTelefono) throws IOException, GeneralSecurityException {
        SSLSocket s = identidad.conectar(host, PUERTO, null, 10000);
        synchronized (this) {
            if (cerrado) {
                s.close();
                throw new IOException("Cancelado");
            }
            socket = s;
        }
        enviar(PEDIDO, new Proto().texto(1, "atvremote").texto(2, nombreTelefono));
        esperar(PEDIDO_OK);
        Proto hexadecimalDeSeis = new Proto().entero(1, 3).entero(2, 6);
        enviar(OPCIONES, new Proto().mensaje(1, hexadecimalDeSeis).entero(3, 1));
        esperar(OPCIONES);
        enviar(CONFIGURACION, new Proto().mensaje(1, hexadecimalDeSeis).entero(2, 1));
        esperar(CONFIGURACION_OK);
    }

    /** @return la huella de la tele, para reconocerla después */
    public String confirmar(String codigo) throws IOException, GeneralSecurityException, CodigoIncorrecto {
        X509Certificate tele = (X509Certificate) socket.getSession().getPeerCertificates()[0];
        byte[] secreto = secreto((RSAPublicKey) identidad.certificado.getPublicKey(),
                (RSAPublicKey) tele.getPublicKey(), codigo);
        enviar(SECRETO, new Proto().bytes(1, secreto));
        esperar(SECRETO_OK);
        return Identidad.huella(tele);
    }

    /** El primer byte del código es un control: tiene que coincidir con el primero del resultado. */
    static byte[] secreto(RSAPublicKey telefono, RSAPublicKey tele, String codigo)
            throws GeneralSecurityException, CodigoIncorrecto {
        if (!codigo.matches("[0-9A-Fa-f]{6}")) throw new CodigoIncorrecto();
        byte[] c = Identidad.hex(codigo);
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        d.update(sinSigno(telefono.getModulus()));
        d.update(sinSigno(telefono.getPublicExponent()));
        d.update(sinSigno(tele.getModulus()));
        d.update(sinSigno(tele.getPublicExponent()));
        d.update(c, 1, 2);
        byte[] r = d.digest();
        if (r[0] != c[0]) throw new CodigoIncorrecto();
        return r;
    }

    private static byte[] sinSigno(BigInteger n) {
        byte[] b = n.toByteArray();
        return b[0] == 0 ? java.util.Arrays.copyOfRange(b, 1, b.length) : b;
    }

    private void enviar(int campo, Proto mensaje) throws IOException {
        socket.getOutputStream().write(new Proto().entero(1, 2).entero(2, 200).mensaje(campo, mensaje).conLargo());
        socket.getOutputStream().flush();
    }

    private void esperar(int campo) throws IOException {
        Proto.Lector l = new Proto.Lector(Proto.leerMensaje(socket.getInputStream()));
        boolean llego = false;
        while (l.siguiente()) {
            if (l.campo == 2 && l.entero != 200) throw new IOException("La tele rechazó el emparejamiento (" + l.entero + ")");
            if (l.campo == campo) llego = true;
        }
        if (!llego) throw new IOException("Respuesta inesperada de la tele");
    }

    /** Se puede llamar desde otro hilo para cancelar. */
    @Override public synchronized void close() throws IOException {
        cerrado = true;
        if (socket != null) socket.close();
    }
}
