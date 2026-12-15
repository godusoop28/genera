package com.c21genera.backup.archive;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.Instant;
import java.util.List;

/** Índice del respaldo: va al final del archivo y sirve para comprobar que no falta ni cambió nada. */
public record BackupManifest(
    int format,
    Instant createdAt,
    /* Última migración aplicada: la restauración deja la base en esta misma versión. */
    String schemaVersion,
    List<TableData> tables,
    List<SequenceValue> sequences,
    List<StoredFile> files,
    /* Archivos que la base menciona y el almacenamiento ya no tenía al respaldar. */
    List<String> missingFiles) {

  public static final int FORMAT = 1;
  public static final String ENTRY = "manifest.json";

  public record TableData(String name, List<String> columns, long rows, String entry, String sha256) {}

  public record SequenceValue(String name, long lastValue, boolean called) {}

  public record StoredFile(String key, String entry, long size, String sha256) {}

  @JsonIgnore
  public long totalRows() {
    return tables.stream().mapToLong(TableData::rows).sum();
  }
}
