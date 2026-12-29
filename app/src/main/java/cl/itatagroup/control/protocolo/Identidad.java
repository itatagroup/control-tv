package cl.itatagroup.control.protocolo;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;

/**
 * Clave y certificado autofirmado de este teléfono. La tele reconoce al teléfono por este certificado, así que
 * se crea una sola vez. El certificado se arma a mano (DER) porque Android no trae cómo crearlo sin librerías.
 */
public final class Identidad {
    private static final int ESPERA_CONEXION_MS = 4000;

    public final PrivateKey clave;
    public final X509Certificate certificado;

    private Identidad(PrivateKey clave, X509Certificate certificado) {
        this.clave = clave;
        this.certificado = certificado;
    }

    public static Identidad leer(byte[] clavePkcs8, byte[] certificadoDer) throws GeneralSecurityException {
        return new Identidad(
                KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(clavePkcs8)),
                (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(new ByteArrayInputStream(certificadoDer)));
    }

    public static Identidad crear() throws GeneralSecurityException {
        KeyPairGenerator generador = KeyPairGenerator.getInstance("RSA");
        generador.initialize(2048);
        KeyPair par = generador.generateKeyPair();

        byte[] sha256ConRsa = der(0x30, der(0x06, hex("2A864886F70D01010B")), der(0x05));
        BigInteger serie = new BigInteger(120, new SecureRandom()).setBit(120);
        // El nombre lleva algo propio de cada teléfono: la tele guarda uno solo por nombre y el último borraría al anterior.
        byte[] nombre = der(0x30, der(0x31, der(0x30, der(0x06, hex("550403")),
                der(0x0C, ("control-tv " + serie.toString(16).substring(0, 12)).getBytes(StandardCharsets.UTF_8)))));
        byte[] vigencia = der(0x30,
                der(0x17, "200101000000Z".getBytes(StandardCharsets.US_ASCII)),
                der(0x18, "20991231235959Z".getBytes(StandardCharsets.US_ASCII)));
        byte[] cuerpo = der(0x30,
                der(0xA0, der(0x02, new byte[] {2})), // versión 3
                der(0x02, serie.toByteArray()),
                sha256ConRsa, nombre, vigencia, nombre,
                par.getPublic().getEncoded());

        Signature firma = Signature.getInstance("SHA256withRSA");
        firma.initSign(par.getPrivate());
        firma.update(cuerpo);
        byte[] certificado = der(0x30, cuerpo, sha256ConRsa, der(0x03, new byte[] {0}, firma.sign()));
        return leer(par.getPrivate().getEncoded(), certificado);
    }

    /** Huella con que se recuerda a una tele: si otra responde en su lugar, no se le manda nada. */
    public static String huella(X509Certificate certificado) throws GeneralSecurityException {
        StringBuilder s = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(certificado.getEncoded())) {
            s.append(String.format("%02x", b));
        }
        return s.toString();
    }

    /**
     * Abre TLS presentando este certificado.
     *
     * @param huellaEsperada la de la tele emparejada, o null al emparejar (ahí la valida el código en pantalla)
     */
    SSLSocket conectar(String host, int puerto, final String huellaEsperada, int esperaLecturaMs)
            throws IOException, GeneralSecurityException {
        SSLContext contexto = SSLContext.getInstance("TLS");
        contexto.init(new KeyManager[] {new MiClave()}, new TrustManager[] {new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] c, String t) throws CertificateException {
                throw new CertificateException();
            }

            @Override public void checkServerTrusted(X509Certificate[] c, String t) throws CertificateException {
                if (huellaEsperada == null) return;
                try {
                    if (huellaEsperada.equals(huella(c[0]))) return;
                } catch (GeneralSecurityException e) {
                    throw new CertificateException(e);
                }
                throw new CertificateException("El certificado no es el de la tele emparejada");
            }

            @Override public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        }}, null);

        Socket plano = new Socket();
        try {
            plano.connect(new InetSocketAddress(host, puerto), ESPERA_CONEXION_MS);
            plano.setTcpNoDelay(true);
            plano.setSoTimeout(esperaLecturaMs);
            SSLSocket seguro = (SSLSocket) contexto.getSocketFactory().createSocket(plano, host, puerto, true);
            seguro.startHandshake();
            return seguro;
        } catch (IOException | RuntimeException e) {
            plano.close();
            throw e;
        }
    }

    /** Presenta siempre el mismo certificado, sin importar qué emisores diga aceptar la tele. */
    private final class MiClave extends X509ExtendedKeyManager {
        @Override public String chooseClientAlias(String[] tipos, Principal[] emisores, Socket s) { return "k"; }
        @Override public String chooseEngineClientAlias(String[] tipos, Principal[] emisores, SSLEngine e) { return "k"; }
        @Override public String chooseServerAlias(String tipo, Principal[] emisores, Socket s) { return null; }
        @Override public String[] getClientAliases(String tipo, Principal[] emisores) { return new String[] {"k"}; }
        @Override public String[] getServerAliases(String tipo, Principal[] emisores) { return null; }
        @Override public X509Certificate[] getCertificateChain(String a) { return new X509Certificate[] {certificado}; }
        @Override public PrivateKey getPrivateKey(String a) { return clave; }
    }

    private static byte[] der(int etiqueta, byte[]... partes) {
        ByteArrayOutputStream contenido = new ByteArrayOutputStream();
        for (byte[] p : partes) contenido.write(p, 0, p.length);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(etiqueta);
        int n = contenido.size();
        if (n < 0x80) {
            o.write(n);
        } else if (n < 0x100) {
            o.write(0x81);
            o.write(n);
        } else {
            o.write(0x82);
            o.write(n >> 8);
            o.write(n);
        }
        byte[] c = contenido.toByteArray();
        o.write(c, 0, c.length);
        return o.toByteArray();
    }

    static byte[] hex(String s) {
        byte[] r = new byte[s.length() / 2];
        for (int i = 0; i < r.length; i++) r[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return r;
    }
}
