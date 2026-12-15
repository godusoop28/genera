package com.c21genera.backup.archive;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Cifrado del respaldo con la contraseña que escribe quien lo genera (no se guarda en ningún lado).
 * AES-256-GCM por bloques de 1 MB, para cifrar y leer archivos de varios GB sin cargarlos en memoria.
 *
 * <p>Formato: {@code "C21BK1\n" | iteraciones(4) | sal(16) | prefijo(4)} y luego bloques
 * {@code final(1) | largo(4) | cifrado+etiqueta}. Cada bloque autentica el encabezado, su posición y
 * si es el último: alterar, reordenar, quitar bloques o cortar el archivo se detecta al leerlo.
 */
public final class BackupCipher {

  /** La contraseña no es la del respaldo, o el archivo está dañado, incompleto o alterado. */
  public static class BackupUnreadableException extends IOException {
    public BackupUnreadableException(String message) {
      super(message);
    }
  }

  private static final byte[] MAGIC = "C21BK1\n".getBytes(StandardCharsets.US_ASCII);
  private static final int HEADER = MAGIC.length + 24;
  private static final int ITERATIONS = 600_000;
  private static final int CHUNK = 1024 * 1024;
  private static final int TAG = 16;

  private BackupCipher() {}

  public static OutputStream encrypt(OutputStream out, char[] password) throws IOException {
    byte[] random = new byte[20];
    new SecureRandom().nextBytes(random);
    byte[] header = ByteBuffer.allocate(HEADER).put(MAGIC).putInt(ITERATIONS).put(random).array();
    out.write(header);
    return new Encrypting(new DataOutputStream(out), header, key(header, password));
  }

  public static InputStream decrypt(InputStream in, char[] password) throws IOException {
    byte[] header = in.readNBytes(HEADER);
    if (header.length != HEADER || !Arrays.equals(MAGIC, Arrays.copyOf(header, MAGIC.length))) {
      throw new BackupUnreadableException("El archivo no es un respaldo de Genera.");
    }
    return new Decrypting(in, header, key(header, password));
  }

  private static SecretKey key(byte[] header, char[] password) throws IOException {
    ByteBuffer buffer = ByteBuffer.wrap(header, MAGIC.length, 20);
    int iterations = buffer.getInt();
    if (iterations < 100_000 || iterations > 10_000_000) {
      throw new BackupUnreadableException("El encabezado del respaldo está dañado.");
    }
    byte[] salt = new byte[16];
    buffer.get(salt);
    PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
    try {
      return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(), "AES");
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    } finally {
      spec.clearPassword();
    }
  }

  private static Cipher cipher(int mode, SecretKey key, byte[] header, long index, boolean last) throws GeneralSecurityException {
    // La sal es nueva en cada respaldo, y por tanto la llave: el contador nunca repite un nonce con la misma llave.
    byte[] nonce = ByteBuffer.allocate(12).put(header, HEADER - 4, 4).putLong(index).array();
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(mode, key, new GCMParameterSpec(TAG * 8, nonce));
    cipher.updateAAD(header);
    cipher.updateAAD(ByteBuffer.allocate(9).putLong(index).put((byte) (last ? 1 : 0)).array());
    return cipher;
  }

  private static final class Encrypting extends OutputStream {
    private final DataOutputStream out;
    private final byte[] header;
    private final SecretKey key;
    private final byte[] buffer = new byte[CHUNK];
    private int used;
    private long index;
    private boolean closed;

    Encrypting(DataOutputStream out, byte[] header, SecretKey key) {
      this.out = out;
      this.header = header;
      this.key = key;
    }

    @Override
    public void write(int b) throws IOException {
      write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] data, int offset, int length) throws IOException {
      while (length > 0) {
        if (used == CHUNK) {
          flushChunk(false);
        }
        int n = Math.min(length, CHUNK - used);
        System.arraycopy(data, offset, buffer, used, n);
        used += n;
        offset += n;
        length -= n;
      }
    }

    private void flushChunk(boolean last) throws IOException {
      try {
        byte[] sealed = cipher(Cipher.ENCRYPT_MODE, key, header, index++, last).doFinal(buffer, 0, used);
        out.writeBoolean(last);
        out.writeInt(sealed.length);
        out.write(sealed);
        used = 0;
      } catch (GeneralSecurityException e) {
        throw new IOException("No se pudo cifrar el respaldo", e);
      }
    }

    @Override
    public void close() throws IOException {
      if (!closed) {
        closed = true;
        try (out) {
          flushChunk(true);
        }
      }
    }
  }

  private static final class Decrypting extends InputStream {
    private final InputStream in;
    private final byte[] header;
    private final SecretKey key;
    private byte[] plain = new byte[0];
    private int position;
    private long index;
    private boolean last;

    Decrypting(InputStream in, byte[] header, SecretKey key) {
      this.in = in;
      this.header = header;
      this.key = key;
    }

    @Override
    public int read() throws IOException {
      byte[] one = new byte[1];
      return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] data, int offset, int length) throws IOException {
      if (length == 0) {
        return 0;
      }
      while (position == plain.length) {
        if (last) {
          return -1;
        }
        nextChunk();
      }
      int n = Math.min(length, plain.length - position);
      System.arraycopy(plain, position, data, offset, n);
      position += n;
      return n;
    }

    private void nextChunk() throws IOException {
      byte[] head = in.readNBytes(5);
      if (head.length < 5) {
        throw incomplete();
      }
      boolean isLast = head[0] == 1;
      int length = ByteBuffer.wrap(head, 1, 4).getInt();
      if (length < TAG || length > CHUNK + TAG) {
        throw new BackupUnreadableException("El archivo de respaldo está dañado.");
      }
      byte[] sealed = in.readNBytes(length);
      if (sealed.length < length) {
        throw incomplete();
      }
      try {
        plain = cipher(Cipher.DECRYPT_MODE, key, header, index, isLast).doFinal(sealed);
      } catch (GeneralSecurityException e) {
        throw new BackupUnreadableException(
            index == 0 ? "La contraseña no es la de este respaldo, o el archivo está dañado." : "El archivo de respaldo está dañado o fue alterado.");
      }
      index++;
      position = 0;
      last = isLast;
    }

    private static BackupUnreadableException incomplete() {
      return new BackupUnreadableException("El archivo de respaldo está incompleto (se cortó la descarga o la copia).");
    }

    @Override
    public void close() throws IOException {
      in.close();
    }
  }
}
