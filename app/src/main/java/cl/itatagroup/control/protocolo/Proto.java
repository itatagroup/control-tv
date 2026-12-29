package cl.itatagroup.control.protocolo;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Lo mínimo de protobuf que usa el protocolo: enteros (varint) y campos con largo (texto, bytes, mensajes). */
public final class Proto {
    /** Ningún mensaje real se acerca a esto; evita reservar memoria por un largo corrupto. */
    private static final int LARGO_MAXIMO = 1 << 20;

    private final ByteArrayOutputStream salida = new ByteArrayOutputStream();

    public Proto entero(int campo, long valor) {
        varint(salida, (long) campo << 3);
        varint(salida, valor);
        return this;
    }

    public Proto bytes(int campo, byte[] valor) {
        varint(salida, (long) campo << 3 | 2);
        varint(salida, valor.length);
        salida.write(valor, 0, valor.length);
        return this;
    }

    public Proto texto(int campo, String valor) {
        return bytes(campo, valor.getBytes(StandardCharsets.UTF_8));
    }

    public Proto mensaje(int campo, Proto valor) {
        return bytes(campo, valor.listo());
    }

    public byte[] listo() {
        return salida.toByteArray();
    }

    /** El mensaje precedido de su largo, como viaja por el socket. */
    public byte[] conLargo() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        varint(o, salida.size());
        byte[] cuerpo = listo();
        o.write(cuerpo, 0, cuerpo.length);
        return o.toByteArray();
    }

    private static void varint(ByteArrayOutputStream o, long v) {
        while ((v & ~0x7FL) != 0) {
            o.write((int) (v & 0x7F | 0x80));
            v >>>= 7;
        }
        o.write((int) v);
    }

    /** Lee del socket un mensaje precedido de su largo. */
    public static byte[] leerMensaje(InputStream in) throws IOException {
        long largo = 0;
        for (int corrimiento = 0; ; corrimiento += 7) {
            int b = in.read();
            if (b < 0) throw new EOFException("La tele cerró la conexión");
            largo |= (long) (b & 0x7F) << corrimiento;
            if ((b & 0x80) == 0) break;
            if (corrimiento >= 28) throw new IOException("Largo de mensaje inválido");
        }
        if (largo > LARGO_MAXIMO) throw new IOException("Mensaje demasiado largo: " + largo);
        byte[] cuerpo = new byte[(int) largo];
        int leidos = 0;
        while (leidos < cuerpo.length) {
            int n = in.read(cuerpo, leidos, cuerpo.length - leidos);
            if (n < 0) throw new EOFException("Mensaje cortado");
            leidos += n;
        }
        return cuerpo;
    }

    /** Recorre los campos de un mensaje: {@code while (l.siguiente()) switch (l.campo) ...}. */
    public static final class Lector {
        private final byte[] datos;
        private int pos;
        public int campo;
        /** Valor de los campos enteros. */
        public long entero;
        /** Contenido de los campos con largo; vacío en los enteros. */
        public byte[] bytes = new byte[0];

        public Lector(byte[] datos) {
            this.datos = datos;
        }

        public boolean siguiente() throws IOException {
            if (pos >= datos.length) return false;
            long etiqueta = varint();
            campo = (int) (etiqueta >>> 3);
            entero = 0;
            bytes = new byte[0];
            switch ((int) (etiqueta & 7)) {
                case 0: entero = varint(); break;
                case 1: tomar(8); break;
                case 2: bytes = tomar(varint()); break;
                case 5: tomar(4); break;
                default: throw new IOException("Tipo de campo desconocido: " + (etiqueta & 7));
            }
            return true;
        }

        private byte[] tomar(long largo) throws IOException {
            if (largo < 0 || largo > datos.length - pos) throw new EOFException("Campo cortado");
            byte[] r = java.util.Arrays.copyOfRange(datos, pos, pos + (int) largo);
            pos += (int) largo;
            return r;
        }

        private long varint() throws IOException {
            long v = 0;
            for (int corrimiento = 0; corrimiento < 64; corrimiento += 7) {
                if (pos >= datos.length) throw new EOFException("Entero cortado");
                byte b = datos[pos++];
                v |= (long) (b & 0x7F) << corrimiento;
                if ((b & 0x80) == 0) return v;
            }
            throw new IOException("Entero demasiado largo");
        }
    }
}
