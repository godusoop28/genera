package com.c21genera.backup.archive;

import com.c21genera.backup.archive.BackupCipher.BackupUnreadableException;
import com.c21genera.backup.archive.BackupManifest.SequenceValue;
import com.c21genera.backup.archive.BackupManifest.StoredFile;
import com.c21genera.backup.archive.BackupManifest.TableData;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.postgresql.PGConnection;

/** Comprueba y restaura un respaldo. Restaurar solo escribe en una base vacía y una carpeta vacía. */
public final class BackupReader {

  private final Path file;
  private final char[] password;
  private final ObjectMapper mapper;

  public BackupReader(Path file, char[] password, ObjectMapper mapper) {
    this.file = file;
    this.password = password;
    this.mapper = mapper;
  }

  /** Lee el archivo completo y compara cada tabla y cada archivo con la huella del índice. */
  public BackupManifest verify() throws IOException {
    Map<String, String> found = new HashMap<>();
    BackupManifest manifest = null;
    try (InputStream decrypted = decrypted()) {
      ZipInputStream zip = new ZipInputStream(decrypted);
      for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
        if (entry.getName().equals(BackupManifest.ENTRY)) {
          manifest = mapper.readValue(zip.readAllBytes(), BackupManifest.class);
        } else {
          Digesting digesting = new Digesting(OutputStream.nullOutputStream());
          zip.transferTo(digesting);
          found.put(entry.getName(), digesting.hex());
        }
      }
      // El ZIP se acaba antes que el archivo: se lee hasta el último bloque para detectar que esté cortado.
      decrypted.transferTo(OutputStream.nullOutputStream());
    }
    if (manifest == null) {
      throw new BackupUnreadableException("Al respaldo le falta su índice.");
    }
    if (manifest.format() != BackupManifest.FORMAT) {
      throw new BackupUnreadableException("El respaldo es de otro formato (" + manifest.format() + "); usa la versión del sistema que lo generó.");
    }
    for (TableData table : manifest.tables()) {
      check(found, table.entry(), table.sha256(), "la tabla " + table.name());
    }
    for (StoredFile stored : manifest.files()) {
      check(found, stored.entry(), stored.sha256(), "el archivo " + stored.key());
    }
    return manifest;
  }

  private static void check(Map<String, String> found, String entry, String sha256, String what) throws IOException {
    if (!sha256.equals(found.get(entry))) {
      throw new BackupUnreadableException("En el respaldo falta o está dañado: " + what + ".");
    }
  }

  /** filesDir queda con la misma estructura que usa STORAGE_PROVIDER=filesystem. */
  public BackupManifest restore(DataSource target, Path filesDir) throws IOException, SQLException {
    BackupManifest manifest = verify();
    requireEmpty(target, filesDir);
    Flyway.configure(BackupReader.class.getClassLoader())
        .dataSource(target)
        .locations("classpath:db/migration")
        .target(manifest.schemaVersion())
        .load()
        .migrate();
    Map<String, TableData> tables = new HashMap<>();
    manifest.tables().forEach(t -> tables.put(t.entry(), t));
    Map<String, StoredFile> files = new HashMap<>();
    manifest.files().forEach(f -> files.put(f.entry(), f));
    Path root = filesDir.toAbsolutePath().normalize();
    Files.createDirectories(root);
    try (Connection connection = target.getConnection()) {
      connection.setAutoCommit(false);
      requireSameTables(connection, manifest);
      // Las relaciones se quitan para cargar en cualquier orden y se vuelven a crear al final, lo que las comprueba.
      String foreignKeys = " FROM pg_constraint WHERE contype = 'f' AND connamespace = 'public'::regnamespace";
      List<String> drop =
          BackupWriter.strings(connection, "SELECT format('ALTER TABLE %s DROP CONSTRAINT %I', conrelid::regclass, conname)" + foreignKeys);
      List<String> create =
          BackupWriter.strings(
              connection, "SELECT format('ALTER TABLE %s ADD CONSTRAINT %I %s', conrelid::regclass, conname, pg_get_constraintdef(oid))" + foreignKeys);
      run(connection, drop);
      // Las migraciones siembran catálogos (roles, permisos…): manda lo que traía el respaldo.
      run(connection, List.of("TRUNCATE " + BackupWriter.quoted(manifest.tables().stream().map(TableData::name).toList())));
      try (ZipInputStream zip = new ZipInputStream(decrypted())) {
        for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
          TableData table = tables.get(entry.getName());
          StoredFile stored = files.get(entry.getName());
          if (table != null) {
            load(connection, table, keepOpen(zip));
          } else if (stored != null) {
            Path destination = root.resolve(stored.key()).normalize();
            if (!destination.startsWith(root)) {
              throw new BackupUnreadableException("El respaldo trae una ruta de archivo inválida.");
            }
            Files.createDirectories(destination.getParent());
            Files.copy(zip, destination);
          }
        }
      }
      run(connection, create);
      for (SequenceValue s : manifest.sequences()) {
        String name = "public." + BackupWriter.quote(s.name());
        BackupWriter.strings(connection, "SELECT setval('" + name.replace("'", "''") + "', " + s.lastValue() + ", " + s.called() + ")");
      }
      connection.commit();
    }
    return manifest;
  }

  private static void load(Connection connection, TableData table, InputStream in) throws IOException, SQLException {
    long rows =
        connection
            .unwrap(PGConnection.class)
            .getCopyAPI()
            .copyIn("COPY public." + BackupWriter.quote(table.name()) + " (" + BackupWriter.quoted(table.columns()) + ") FROM STDIN", in);
    if (rows != table.rows()) {
      throw new BackupUnreadableException("La tabla " + table.name() + " quedó con " + rows + " renglones en vez de " + table.rows() + ".");
    }
  }

  private static void requireEmpty(DataSource target, Path filesDir) throws IOException, SQLException {
    try (Connection connection = target.getConnection()) {
      if (!BackupWriter.strings(connection, "SELECT tablename FROM pg_tables WHERE schemaname = 'public'").isEmpty()) {
        throw new IllegalStateException("La base de destino no está vacía. Restaura en una base nueva: nunca se sobrescribe una con datos.");
      }
    }
    if (Files.exists(filesDir)) {
      try (Stream<Path> content = Files.list(filesDir)) {
        if (content.findAny().isPresent()) {
          throw new IllegalStateException("La carpeta de archivos no está vacía. Usa una carpeta nueva.");
        }
      }
    }
  }

  private static void requireSameTables(Connection connection, BackupManifest manifest) throws SQLException {
    TreeSet<String> backedUp = new TreeSet<>(manifest.tables().stream().map(TableData::name).toList());
    if (!backedUp.equals(new TreeSet<>(BackupWriter.tables(connection)))) {
      throw new IllegalStateException("Las tablas del respaldo no coinciden con las de esta versión del sistema; usa la versión que lo generó o una posterior.");
    }
  }

  private static void run(Connection connection, List<String> statements) throws SQLException {
    try (Statement statement = connection.createStatement()) {
      for (String sql : statements) {
        statement.execute(sql);
      }
    }
  }

  private InputStream decrypted() throws IOException {
    InputStream in = new BufferedInputStream(Files.newInputStream(file), 1 << 16);
    try {
      return BackupCipher.decrypt(in, password);
    } catch (IOException e) {
      in.close();
      throw e;
    }
  }

  private static InputStream keepOpen(InputStream in) {
    return new FilterInputStream(in) {
      @Override
      public void close() {
        // La entrada se lee dentro del ZIP, que sigue abierto.
      }
    };
  }
}
