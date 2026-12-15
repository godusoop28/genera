package com.c21genera.backup.archive;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Cuenta y calcula la huella de lo que pasa; al cerrarse no cierra el destino (una entrada dentro del ZIP). */
public final class Digesting extends FilterOutputStream {

  private final MessageDigest digest;
  private long size;

  public Digesting(OutputStream out) {
    super(out);
    try {
      this.digest = MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  @Override
  public void write(int b) throws IOException {
    write(new byte[] {(byte) b}, 0, 1);
  }

  @Override
  public void write(byte[] data, int offset, int length) throws IOException {
    out.write(data, offset, length);
    digest.update(data, offset, length);
    size += length;
  }

  @Override
  public void close() throws IOException {
    flush();
  }

  public long size() {
    return size;
  }

  /** Una sola vez, al terminar. */
  public String hex() {
    return HexFormat.of().formatHex(digest.digest());
  }
}
