package com.c21genera.backup.archive;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Si una migración nueva agrega una columna "*_key", alguien debe decidir si apunta a un archivo: si no, el respaldo lo omitiría. */
class StorageKeyColumnsTest {

  private static final Pattern COLUMN =
      Pattern.compile("^\\s*(?:ADD COLUMN\\s+)?(?:IF NOT EXISTS\\s+)?([a-z_0-9]*_keys?(?:_[a-z]+)?)\\s+(?:TEXT|VARCHAR|JSONB)", Pattern.MULTILINE);
  private static final Pattern INLINE = Pattern.compile("ADD COLUMN\\s+([a-z_0-9]*_keys?(?:_[a-z]+)?)\\s");

  @Test
  void everyKeyColumnIsClassified() throws IOException {
    TreeSet<String> columns = new TreeSet<>();
    List<Path> migrations;
    try (Stream<Path> files = Files.list(Path.of("src/main/resources/db/migration"))) {
      migrations = files.toList();
    }
    for (Path migration : migrations) {
      String sql = Files.readString(migration);
      for (Pattern pattern : List.of(COLUMN, INLINE)) {
        Matcher m = pattern.matcher(sql);
        while (m.find()) {
          columns.add(m.group(1));
        }
      }
    }
    assertThat(columns).contains("storage_key_original", "signed_package_key", "photo_keys");
    assertThat(columns)
        .allSatisfy(c -> assertThat(StorageKeyColumns.isFile(c) || StorageKeyColumns.NOT_FILES.contains(c) || c.startsWith("property_key_")).as(c).isTrue());
  }
}
