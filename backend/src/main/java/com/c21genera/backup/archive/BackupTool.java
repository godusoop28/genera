package com.c21genera.backup.archive;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.Console;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * Comprobar o restaurar un respaldo desde la terminal, sin levantar el sistema (ver README, "Respaldos"):
 *
 * <pre>
 * java -Dloader.main=com.c21genera.backup.archive.BackupTool -cp app.jar \
 *   org.springframework.boot.loader.launch.PropertiesLauncher verify respaldo.c21backup
 * … restore respaldo.c21backup carpeta-de-archivos   (con RESTORE_DATABASE_URL/USERNAME/PASSWORD)
 * </pre>
 *
 * La contraseña se pide en pantalla o se toma de BACKUP_PASSWORD; nunca va como argumento, donde
 * quedaría en el historial. La base de destino usa variables propias para no tomar por error las de producción.
 */
public final class BackupTool {

  private BackupTool() {}

  public static void main(String[] args) {
    System.exit(run(args));
  }

  static int run(String... args) {
    PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
    boolean verify = args.length == 2 && args[0].equals("verify");
    boolean restore = args.length == 3 && args[0].equals("restore");
    if (!verify && !restore) {
      out.println("Uso: verify <respaldo>  |  restore <respaldo> <carpeta vacía para los archivos>");
      return 2;
    }
    try {
      Path file = Path.of(args[1]);
      if (!Files.isRegularFile(file)) {
        out.println("No existe el archivo " + file);
        return 2;
      }
      BackupReader reader = new BackupReader(file, password(), new ObjectMapper().registerModule(new JavaTimeModule()));
      BackupManifest manifest;
      if (verify) {
        manifest = reader.verify();
        out.println("El respaldo está completo y se puede leer.");
      } else {
        PGSimpleDataSource target = new PGSimpleDataSource();
        target.setURL(required("RESTORE_DATABASE_URL"));
        target.setUser(required("RESTORE_DATABASE_USERNAME"));
        target.setPassword(required("RESTORE_DATABASE_PASSWORD"));
        manifest = reader.restore(target, Path.of(args[2]));
        out.println("Respaldo restaurado en la base y la carpeta indicadas.");
      }
      out.println("  Generado: " + manifest.createdAt() + " (UTC), versión de la base " + manifest.schemaVersion());
      out.println("  Tablas: " + manifest.tables().size() + ", renglones: " + manifest.totalRows() + ", archivos: " + manifest.files().size());
      if (!manifest.missingFiles().isEmpty()) {
        out.println("  Archivos que ya faltaban al generarlo (" + manifest.missingFiles().size() + "):");
        manifest.missingFiles().forEach(key -> out.println("    " + key));
      }
      return 0;
    } catch (Exception e) {
      out.println("ERROR: " + e.getMessage());
      return 1;
    }
  }

  private static String required(String name) {
    String value = System.getenv(name);
    if (value == null || value.isBlank()) {
      throw new IllegalStateException("Falta la variable " + name + " (la base NUEVA donde se va a restaurar).");
    }
    return value;
  }

  private static char[] password() {
    String fromEnv = System.getenv("BACKUP_PASSWORD");
    if (fromEnv != null && !fromEnv.isEmpty()) {
      return fromEnv.toCharArray();
    }
    Console console = System.console();
    char[] typed = console == null ? null : console.readPassword("Contraseña del respaldo: ");
    if (typed == null || typed.length == 0) {
      throw new IllegalStateException("Escribe la contraseña del respaldo o define BACKUP_PASSWORD.");
    }
    return typed;
  }
}
