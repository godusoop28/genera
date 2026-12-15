package com.c21genera.backup.archive;

import com.c21genera.backup.archive.BackupManifest.SequenceValue;
import com.c21genera.backup.archive.BackupManifest.StoredFile;
import com.c21genera.backup.archive.BackupManifest.TableData;
import com.c21genera.shared.storage.FileStorage;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.sql.DataSource;
import org.postgresql.PGConnection;

/** Escribe el respaldo: todas las tablas de una misma foto de la base, y cada archivo que mencionan. */
public final class BackupWriter {

  /** Los formatos legales viajan dentro del propio programa, no en el almacenamiento. */
  private static final String BUNDLED_TEMPLATES = "legal-templates/";
  /** Lista de páginas normalizadas de un documento (ProcessedStorageKeys): la base solo conoce este índice. */
  private static final Pattern PAGE_MANIFEST = Pattern.compile("processed/[^/]+/manifest-[^/]+\\.json");

  private final DataSource dataSource;
  private final FileStorage storage;
  private final ObjectMapper mapper;

  public BackupWriter(DataSource dataSource, FileStorage storage, ObjectMapper mapper) {
    this.dataSource = dataSource;
    this.storage = storage;
    this.mapper = mapper;
  }

  /** Cierra {@code out}. Cualquier error de lectura hace fallar el respaldo completo; nunca queda uno a medias como bueno. */
  public BackupManifest write(OutputStream out, char[] password, Instant now) throws IOException, SQLException {
    try (ZipOutputStream zip = new ZipOutputStream(BackupCipher.encrypt(out, password))) {
      // Los PDF e imágenes ya vienen comprimidos: con 1 CPU en el servidor no conviene insistir.
      zip.setLevel(Deflater.BEST_SPEED);
      List<TableData> tables = new ArrayList<>();
      List<SequenceValue> sequences;
      TreeSet<String> keys = new TreeSet<>();
      String schemaVersion;
      try (Connection connection = dataSource.getConnection()) {
        boolean autoCommit = connection.getAutoCommit();
        int isolation = connection.getTransactionIsolation();
        connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        connection.setReadOnly(true);
        connection.setAutoCommit(false);
        try {
          schemaVersion = schemaVersion(connection);
          for (String table : tables(connection)) {
            List<String> columns = columns(connection, table);
            tables.add(copy(connection, zip, table, columns));
            for (String column : columns) {
              if (StorageKeyColumns.isFile(column)) {
                collectKeys(connection, table, column, keys);
              }
            }
          }
          sequences = sequences(connection);
        } finally {
          connection.rollback();
          connection.setAutoCommit(autoCommit);
          connection.setReadOnly(false);
          connection.setTransactionIsolation(isolation);
        }
      }
      List<StoredFile> files = new ArrayList<>();
      List<String> missing = new ArrayList<>();
      // Cola, no un simple recorrido: un manifiesto de páginas menciona más archivos.
      while (!keys.isEmpty()) {
        String key = keys.pollFirst();
        if (key.startsWith(BUNDLED_TEMPLATES)) {
          continue;
        }
        if (!storage.exists(key)) {
          missing.add(key);
          continue;
        }
        String entry = "files/%07d".formatted(files.size() + 1);
        zip.putNextEntry(new ZipEntry(entry));
        Digesting digesting = new Digesting(zip);
        if (PAGE_MANIFEST.matcher(key).matches()) {
          byte[] json;
          try (InputStream in = storage.get(key)) {
            json = in.readAllBytes();
          }
          digesting.write(json);
          mapper.readTree(json).findValuesAsText("storageKey").forEach(keys::add);
        } else {
          try (InputStream in = storage.get(key)) {
            in.transferTo(digesting);
          }
        }
        zip.closeEntry();
        files.add(new StoredFile(key, entry, digesting.size(), digesting.hex()));
      }
      BackupManifest manifest = new BackupManifest(BackupManifest.FORMAT, now, schemaVersion, tables, sequences, files, missing);
      zip.putNextEntry(new ZipEntry(BackupManifest.ENTRY));
      zip.write(mapper.writeValueAsBytes(manifest));
      zip.closeEntry();
      return manifest;
    }
  }

  private static TableData copy(Connection connection, ZipOutputStream zip, String table, List<String> columns) throws IOException, SQLException {
    String entry = "tables/" + table + ".copy";
    zip.putNextEntry(new ZipEntry(entry));
    Digesting digesting = new Digesting(zip);
    long rows =
        connection.unwrap(PGConnection.class).getCopyAPI().copyOut("COPY public." + quote(table) + " (" + quoted(columns) + ") TO STDOUT", digesting);
    zip.closeEntry();
    return new TableData(table, columns, rows, entry, digesting.hex());
  }

  private void collectKeys(Connection connection, String table, String column, TreeSet<String> keys) throws SQLException, IOException {
    String col = quote(column);
    for (String value : strings(connection, "SELECT DISTINCT " + col + "::text FROM public." + quote(table) + " WHERE " + col + " IS NOT NULL")) {
      if (StorageKeyColumns.isList(column)) {
        keys.addAll(mapper.readValue(value, new TypeReference<List<String>>() {}));
      } else if (!value.isBlank()) {
        keys.add(value);
      }
    }
  }

  static List<String> tables(Connection connection) throws SQLException {
    return strings(connection, "SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history' ORDER BY tablename");
  }

  private static List<String> columns(Connection connection, String table) throws SQLException {
    return strings(
        connection,
        "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = '" + table.replace("'", "''")
            + "' AND is_generated = 'NEVER' ORDER BY ordinal_position");
  }

  private static String schemaVersion(Connection connection) throws SQLException {
    return strings(
            connection, "SELECT version FROM public.flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1")
        .getFirst();
  }

  private static List<SequenceValue> sequences(Connection connection) throws SQLException {
    List<SequenceValue> values = new ArrayList<>();
    for (String name : strings(connection, "SELECT sequencename FROM pg_sequences WHERE schemaname = 'public' ORDER BY sequencename")) {
      try (Statement statement = connection.createStatement();
          ResultSet rs = statement.executeQuery("SELECT last_value, is_called FROM public." + quote(name))) {
        rs.next();
        values.add(new SequenceValue(name, rs.getLong(1), rs.getBoolean(2)));
      }
    }
    return values;
  }

  static List<String> strings(Connection connection, String sql) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rs = statement.executeQuery(sql)) {
      List<String> values = new ArrayList<>();
      while (rs.next()) {
        values.add(rs.getString(1));
      }
      return values;
    }
  }

  static String quoted(List<String> names) {
    return names.stream().map(BackupWriter::quote).collect(Collectors.joining(", "));
  }

  static String quote(String identifier) {
    return "\"" + identifier.replace("\"", "\"\"") + "\"";
  }
}
