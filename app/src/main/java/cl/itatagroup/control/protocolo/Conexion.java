package cl.itatagroup.control.protocolo;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.security.cert.CertificateException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;

/**
 * Conexión de control (puerto 6466). Un hilo lee y otro escribe; nada bloquea a quien llama. Sirve para una sola
 * vez: si se cae, se crea otra. Los avisos llegan desde esos hilos, no desde el de la interfaz.
 */
public final class Conexion {
    static final int PUERTO = 6466;
    /** Cada cuánto se revisa el {@link Plazo} mientras no llega nada. */
    private static final int REVISION_MS = 2000;
    private static final int ESPERA_COMPROBAR_MS = 4000;

    public static final int INICIO_LARGA = 1, FIN_LARGA = 2, CORTA = 3;

    // Lo que esta app usa: latido 1, teclas 2, texto 4, encendido 32, volumen 64, abrir apps 512.
    private static final int FUNCIONES = 1 | 2 | 4 | 32 | 64 | 512;

    private static final int CONFIGURAR = 1, ACTIVAR = 2, LATIDO = 8, LATIDO_OK = 9, TECLA = 10,
            EDICION_TEXTO = 21, ENCENDIDA = 40, VOLUMEN = 50, ABRIR_ENLACE = 90;

    public enum Motivo {
        /** Se cortó la red o la tele no responde: reintentar. */
        CORTE,
        /** Aceptó el saludo TLS y colgó sin decir nada. El Mi TV Stick rechaza así a quien no conoce; repetido, es eso. */
        COLGO,
        /** La tele no reconoce a este teléfono, o no es la misma tele: hay que emparejar. */
        SIN_PERMISO
    }

    public interface Oyente {
        void lista();
        void encendida(boolean si);
        void volumen(int nivel, int maximo, boolean silencio);
        void caida(Motivo motivo, String detalle);
    }

    private final Identidad identidad;
    private final String host;
    private final String huella;
    private final Oyente oyente;
    private final ExecutorService escritura = Executors.newSingleThreadExecutor();
    private final Plazo plazo = new Plazo(ahora());
    private volatile SSLSocket socket;
    private volatile boolean lista;
    private volatile boolean cerrada;
    private volatile long contadorTeclado, contadorCampo;

    public Conexion(Identidad identidad, String host, String huella, Oyente oyente) {
        this.identidad = identidad;
        this.host = host;
        this.huella = huella;
        this.oyente = oyente;
    }

    public void abrir() {
        new Thread(this::leer, "control-lectura").start();
    }

    private void leer() {
        Motivo motivo = Motivo.CORTE;
        boolean saludada = false;
        String detalle;
        try {
            SSLSocket s = identidad.conectar(host, PUERTO, huella, (int) Plazo.MUERTA_MS);
            socket = s;
            s.setSoTimeout(REVISION_MS);
            plazo.llego(ahora());
            InputStream entrada = new Paciente(s.getInputStream());
            saludada = true;
            while (!cerrada) {
                byte[] mensaje = Proto.leerMensaje(entrada);
                saludada = false;
                atender(mensaje);
            }
            detalle = "";
        } catch (SocketTimeoutException e) {
            detalle = String.valueOf(e.getMessage());
        } catch (IOException | GeneralSecurityException e) {
            // Con TLS 1.3 el rechazo del certificado llega recién en la primera lectura, no al conectar.
            if (!lista && e instanceof SSLException && esPorCertificado(e)) motivo = Motivo.SIN_PERMISO;
            else if (saludada) motivo = Motivo.COLGO;
            detalle = String.valueOf(e.getMessage());
        }
        boolean avisar = !cerrada;
        cerrar();
        cerrarSocket(); // si cerraron mientras conectaba, el de cerrar() no alcanzó a ver el socket
        if (avisar) oyente.caida(motivo, detalle);
    }

    private static long ahora() {
        return System.nanoTime() / 1_000_000;
    }

    /**
     * ¿La tele sigue ahí para esta conexión? Abre y cierra otra al mismo puerto, sin tocar la que está en uso. Si el
     * teléfono ya sale por otra dirección es que cambió de red, y la de antes no sirve aunque la tele responda.
     */
    private boolean responde() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, PUERTO), ESPERA_COMPROBAR_MS);
            return s.getLocalAddress().equals(socket.getLocalAddress());
        } catch (IOException e) {
            return false;
        }
    }

    /** Sigue esperando hasta que venza el {@link Plazo}, sin perder lo que ya se leyó de un mensaje a medias. */
    private final class Paciente extends FilterInputStream {
        Paciente(InputStream in) {
            super(in);
        }

        @Override public int read() throws IOException {
            byte[] b = new byte[1];
            return read(b, 0, 1) < 0 ? -1 : b[0] & 0xFF;
        }

        @Override public int read(byte[] b, int desde, int largo) throws IOException {
            while (true) {
                try {
                    int n = in.read(b, desde, largo);
                    plazo.llego(ahora());
                    return n;
                } catch (SocketTimeoutException e) {
                    if (cerrada || plazo.vencido(ahora())) throw e;
                    if (plazo.dudoso(ahora())) {
                        if (!responde() && !responde()) throw e;
                        plazo.llego(ahora());
                    }
                }
            }
        }
    }

    /** Distingue «no te conozco» de un corte cualquiera durante el saludo TLS, que solo merece reintentar. */
    static boolean esPorCertificado(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof CertificateException) return true;
            String m = String.valueOf(t.getMessage()).toLowerCase(Locale.ROOT);
            if (m.contains("alert") && (m.contains("certificate") || m.contains("unknown_ca") || m.contains("access_denied"))) {
                return true;
            }
        }
        return false;
    }

    private void atender(byte[] mensaje) throws IOException {
        Proto.Lector l = new Proto.Lector(mensaje);
        while (l.siguiente()) {
            switch (l.campo) {
                case CONFIGURAR:
                    enviar(new Proto().mensaje(CONFIGURAR, new Proto().entero(1, FUNCIONES).mensaje(2, new Proto()
                            .texto(1, "control-tv").texto(2, "itatagroup").entero(3, 1).texto(4, "1")
                            .texto(5, "cl.itatagroup.control").texto(6, "1.0.0"))));
                    break;
                case ACTIVAR:
                    enviar(new Proto().mensaje(ACTIVAR, new Proto().entero(1, FUNCIONES)));
                    break;
                case LATIDO:
                    enviar(new Proto().mensaje(LATIDO_OK, new Proto().entero(1, campo(l.bytes, 1))));
                    break;
                case ENCENDIDA:
                    if (!lista) {
                        lista = true;
                        if (!cerrada) oyente.lista();
                    }
                    if (!cerrada) oyente.encendida(campo(l.bytes, 1) != 0);
                    break;
                case EDICION_TEXTO:
                    contadorTeclado = campo(l.bytes, 1);
                    contadorCampo = campo(l.bytes, 2);
                    break;
                case VOLUMEN:
                    if (!cerrada) {
                        oyente.volumen((int) campo(l.bytes, 7), (int) campo(l.bytes, 6), campo(l.bytes, 8) != 0);
                    }
                    break;
                default:
                    break;
            }
        }
    }

    private static long campo(byte[] mensaje, int campo) throws IOException {
        Proto.Lector l = new Proto.Lector(mensaje);
        while (l.siguiente()) if (l.campo == campo) return l.entero;
        return 0;
    }

    /** @param tipo {@link #CORTA}, o {@link #INICIO_LARGA} seguida de {@link #FIN_LARGA} */
    public void tecla(int codigo, int tipo) {
        if (lista) enviar(new Proto().mensaje(TECLA, new Proto().entero(1, codigo).entero(2, tipo)));
    }

    /** Escribe en el campo de texto que la tele tenga abierto. */
    public void texto(String texto) {
        if (!lista || texto.isEmpty()) return;
        int cursor = texto.length() - 1;
        enviar(new Proto().mensaje(EDICION_TEXTO, new Proto()
                .entero(1, contadorTeclado).entero(2, contadorCampo)
                .mensaje(3, new Proto().entero(1, 1).mensaje(2, new Proto()
                        .entero(1, cursor).entero(2, cursor).texto(3, texto)))));
    }

    public void abrirEnlace(String enlace) {
        if (lista) enviar(new Proto().mensaje(ABRIR_ENLACE, new Proto().texto(1, enlace)));
    }

    private void enviar(Proto mensaje) {
        final byte[] datos = mensaje.conLargo();
        try {
            escritura.execute(() -> {
                try {
                    socket.getOutputStream().write(datos);
                    socket.getOutputStream().flush();
                    plazo.enviado(ahora());
                } catch (IOException e) {
                    cerrarSocket(); // despierta al hilo de lectura, que avisa la caída
                }
            });
        } catch (RejectedExecutionException e) {
            // Ya se cerró: no hay a quién mandarle.
        }
    }

    /** Cierra sin avisar. El cierre va en su hilo: en Android, el de la interfaz no puede tocar la red. */
    public void cerrar() {
        cerrada = true;
        try {
            escritura.execute(this::cerrarSocket);
        } catch (RejectedExecutionException e) {
            // Ya estaba cerrada.
        }
        escritura.shutdown();
    }

    private void cerrarSocket() {
        SSLSocket s = socket;
        if (s == null) return;
        try {
            s.close();
        } catch (IOException e) {
            // Se estaba cerrando de todas formas.
        }
    }
}
