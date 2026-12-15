package com.c21genera.backup.archive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.c21genera.backup.archive.BackupCipher.BackupUnreadableException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

class BackupCipherTest {

  private static final char[] PASSWORD = "una contraseña larga".toCharArray();

  @Test
  void roundTripAcrossSeveralChunksAndEmpty() throws IOException {
    for (int size : new int[] {0, 1, 1024 * 1024, 2_500_000}) {
      byte[] data = new byte[size];
      new Random(size).nextBytes(data);
      assertThat(read(seal(data), PASSWORD)).isEqualTo(data);
    }
  }

  @Test
  void rejectsWrongPasswordTamperingAndTruncation() throws IOException {
    byte[] sealed = seal(new byte[2_500_000]);
    assertThatThrownBy(() -> read(sealed, "otra contraseña larga".toCharArray())).isInstanceOf(BackupUnreadableException.class).hasMessageContaining("contraseña");
    byte[] tampered = sealed.clone();
    tampered[2_000_000] ^= 1;
    assertThatThrownBy(() -> read(tampered, PASSWORD)).isInstanceOf(BackupUnreadableException.class);
    assertThatThrownBy(() -> read(Arrays.copyOf(sealed, sealed.length - 10), PASSWORD)).isInstanceOf(BackupUnreadableException.class);
    // Cortado justo entre dos bloques: encabezado (31) + un bloque completo.
    assertThatThrownBy(() -> read(Arrays.copyOf(sealed, 31 + 5 + 1024 * 1024 + 16), PASSWORD))
        .isInstanceOf(BackupUnreadableException.class)
        .hasMessageContaining("incompleto");
  }

  private static byte[] seal(byte[] data) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (OutputStream sealed = BackupCipher.encrypt(out, PASSWORD)) {
      sealed.write(data);
    }
    return out.toByteArray();
  }

  private static byte[] read(byte[] sealed, char[] password) throws IOException {
    return BackupCipher.decrypt(new ByteArrayInputStream(sealed), password).readAllBytes();
  }
}
