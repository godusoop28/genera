package com.c21genera.backup.application;

import com.c21genera.backup.archive.BackupManifest;
import com.c21genera.backup.archive.BackupReader;
import com.c21genera.backup.archive.BackupWriter;
import com.c21genera.backup.archive.Digesting;
import com.c21genera.backup.domain.BackupLog;
import com.c21genera.backup.domain.BackupRun;
import com.c21genera.backup.domain.BackupRun.Status;
import com.c21genera.backup.domain.BackupSettings;
import com.c21genera.backup.domain.BackupSettings.Frequency;
import com.c21genera.backup.infrastructure.BackupLogRepository;
import com.c21genera.backup.infrastructure.BackupRunRepository;
import com.c21genera.backup.infrastructure.BackupSettingsRepository;
import com.c21genera.identity.UserDirectory;
import com.c21genera.identity.UserDirectory.StaffMember;
import com.c21genera.notifications.StaffAlerts;
import com.c21genera.shared.config.CoreConfig;
import com.c21genera.shared.domain.ConflictException;
import com.c21genera.shared.domain.NotFoundException;
import com.c21genera.shared.domain.UnprocessableException;
import com.c21genera.shared.events.Actor;
import com.c21genera.shared.jobs.MemoryRelief;
import com.c21genera.shared.storage.FileStorage;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.IsoFields;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Control de Cambios #58: respaldo completo (base de datos, configuración y archivos con todas sus
 * versiones) en un solo archivo cifrado que la persona guarda donde quiera.
 *
 * <p>Se genera en segundo plano, uno a la vez, y se comprueba leyéndolo completo antes de ofrecerlo.
 * Solo cuenta como exitoso cuando se entrega: el servidor lo conserva 24 horas en disco temporal y
 * después lo borra, así que un respaldo generado pero sin guardar se reporta como tal.
 */
@Service
public class BackupService {

  private static final Logger log = LoggerFactory.getLogger(BackupService.class);

  public static final int MIN_PASSWORD = 12;
  private static final Duration KEEP_FILE = Duration.ofHours(24);
  private static final ZoneId ZONE = ZoneId.of("America/Mexico_City");
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy 'a las' HH:mm").withZone(ZONE);

  private final BackupRunRepository runs;
  private final BackupLogRepository logs;
  private final BackupSettingsRepository settingsRepository;
  private final BackupWriter writer;
  private final ObjectMapper mapper;
  private final UserDirectory users;
  private final StaffAlerts alerts;
  private final Clock clock;
  private final Path workDir;
  private final ExecutorService executor = Executors.newSingleThreadExecutor(CoreConfig.backgroundThreads("respaldo-"));

  /** El respaldo que genera ESTE proceso: uno en RUNNING que no sea este quedó a medias por un reinicio. */
  private UUID running;

  public BackupService(
      BackupRunRepository runs,
      BackupLogRepository logs,
      BackupSettingsRepository settingsRepository,
      DataSource dataSource,
      FileStorage storage,
      ObjectMapper mapper,
      UserDirectory users,
      StaffAlerts alerts,
      Clock clock,
      @Value("${app.backup.work-dir:${java.io.tmpdir}/c21genera-backups}") String workDir) {
    this.runs = runs;
    this.logs = logs;
    this.settingsRepository = settingsRepository;
    this.writer = new BackupWriter(dataSource, storage, mapper);
    this.mapper = mapper;
    this.users = users;
    this.alerts = alerts;
    this.clock = clock;
    this.workDir = Path.of(workDir);
  }

  @PreDestroy
  void shutdown() {
    executor.shutdownNow();
  }

  /** password: protege el archivo; no se guarda ni se puede recuperar. */
  public synchronized BackupRun start(String password, Actor actor) {
    if (password == null || password.length() < MIN_PASSWORD) {
      throw new UnprocessableException("BACKUP_PASSWORD_TOO_SHORT", "La contraseña del respaldo debe tener al menos " + MIN_PASSWORD + " caracteres.");
    }
    if (running != null) {
      throw new ConflictException("BACKUP_RUNNING", "Ya se está generando un respaldo; espera a que termine.");
    }
    reconcile();
    BackupRun run = runs.save(new BackupRun(actor, clock.instant()));
    log(run.getId(), "GENERATED", "Inició un respaldo completo", actor);
    running = run.getId();
    executor.execute(() -> generate(run, password.toCharArray(), actor));
    return run;
  }

  private void generate(BackupRun run, char[] password, Actor actor) {
    Path file = fileOf(run.getId());
    try {
      Files.createDirectories(workDir);
      // Un solo archivo a la vez en el disco del servidor: el anterior ya no hace falta.
      for (BackupRun previous : runs.findByStatusIn(List.of(Status.READY, Status.SAVED))) {
        Files.deleteIfExists(fileOf(previous.getId()));
      }
      reconcile();
      Digesting digesting;
      try (BufferedOutputStream out = new BufferedOutputStream(Files.newOutputStream(file), 1 << 16)) {
        digesting = new Digesting(out);
        writer.write(digesting, password, clock.instant());
      }
      // Se comprueba leyéndolo desde el disco, igual que al restaurarlo.
      BackupManifest manifest = new BackupReader(file, password, mapper).verify();
      run.ready(
          digesting.size(), digesting.hex(), manifest.tables().size(), manifest.totalRows(), manifest.files().size(), manifest.missingFiles(), clock.instant());
      runs.save(run);
      alerts.notifyUser(
          actor.userId(), "BACKUP", "El respaldo está listo: falta guardarlo",
          "Entra a Configuración y guárdalo en tu equipo. Se borra del servidor en 24 horas y, si no lo guardas, no cuenta como respaldo.",
          "/configuracion", null, false);
    } catch (Exception | OutOfMemoryError e) {
      log.error("Falló el respaldo {}", run.getId(), e);
      deleteQuietly(file);
      run.failed("No se pudo completar el respaldo (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")", clock.instant());
      runs.save(run);
      log(run.getId(), "FAILED", run.getError(), actor);
      alerts.notifyUser(actor.userId(), "BACKUP", "El respaldo falló", run.getError() + ". No se generó ningún respaldo; inténtalo de nuevo.", "/configuracion", null, true);
    } finally {
      Arrays.fill(password, '\0');
      synchronized (this) {
        running = null;
      }
      MemoryRelief.afterHeavyWork();
    }
  }

  // --- Entrega ----------------------------------------------------------

  public record Download(BackupRun run, Path file, String filename) {}

  /** Antes de dar la liga temporal: queda registrado quién la pidió. */
  public void requestDownload(UUID id, Actor actor) {
    download(id);
    log(id, "DOWNLOAD_REQUESTED", "Pidió guardar el respaldo", actor);
  }

  public Download download(UUID id) {
    BackupRun run = get(id);
    Path file = fileOf(id);
    if ((run.getStatus() != Status.READY && run.getStatus() != Status.SAVED) || !Files.isRegularFile(file)) {
      throw new NotFoundException("Este respaldo ya no está en el servidor; genera uno nuevo.");
    }
    return new Download(run, file, "respaldo-genera-" + DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm").withZone(ZONE).format(run.getRequestedAt()) + ".c21backup");
  }

  public void saved(UUID id, String detail, Actor actor) {
    BackupRun run = get(id);
    if (run.getStatus() != Status.READY && run.getStatus() != Status.SAVED) {
      throw new ConflictException("BACKUP_NOT_READY", "Este respaldo no está disponible para guardarse.");
    }
    run.saved(clock.instant());
    runs.save(run);
    log(id, "SAVED", detail, actor);
  }

  /** No cambia el estado: el archivo sigue en el servidor y se puede volver a intentar. */
  public void saveFailed(UUID id, Actor actor) {
    get(id);
    log(id, "SAVE_FAILED", "No se pudo guardar el archivo en el equipo", actor);
  }

  // --- Consulta y configuración -----------------------------------------

  public boolean fileAvailable(BackupRun run) {
    return (run.getStatus() == Status.READY || run.getStatus() == Status.SAVED) && Files.isRegularFile(fileOf(run.getId()));
  }

  public List<BackupRun> recent() {
    reconcile();
    return runs.findTop10ByOrderByRequestedAtDesc();
  }

  public Optional<BackupRun> lastSuccessful() {
    return runs.findFirstBySavedAtNotNullOrderBySavedAtDesc();
  }

  public List<BackupLog> history() {
    return logs.findTop30ByOrderByCreatedAtDesc();
  }

  public BackupSettings settings() {
    return settingsRepository.findById(BackupSettings.ID).orElseThrow();
  }

  public List<StaffMember> candidates() {
    return users.activeStaff().stream().filter(u -> "ADMINISTRATOR".equals(u.roleCode())).toList();
  }

  /** responsibleUserId null = todos los administradores. */
  public BackupSettings changeSettings(Frequency frequency, UUID responsibleUserId, Actor actor) {
    if (frequency == null) {
      throw new UnprocessableException("FREQUENCY_REQUIRED", "Elige cada cuánto se envía el recordatorio.");
    }
    StaffMember responsible =
        responsibleUserId == null
            ? null
            : candidates().stream()
                .filter(u -> u.id().equals(responsibleUserId))
                .findFirst()
                .orElseThrow(() -> new UnprocessableException("RESPONSIBLE_INVALID", "El responsable debe ser un administrador activo."));
    BackupSettings settings = settings();
    settings.change(frequency, responsible == null ? null : responsible.id(), responsible == null ? null : responsible.name());
    log(
        null, "SETTINGS",
        "Recordatorio " + label(frequency) + " para " + (responsible == null ? "todos los administradores" : responsible.name()), actor);
    return settingsRepository.save(settings);
  }

  private static String label(Frequency frequency) {
    return frequency == Frequency.WEEKLY ? "semanal" : "mensual";
  }

  // --- Tareas periódicas ------------------------------------------------

  @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT3M")
  void hourly() {
    reconcile();
    remind();
  }

  /** Un aviso por mes (o semana); solo recuerda, no significa que se haya hecho un respaldo. */
  void remind() {
    LocalDate today = LocalDate.ofInstant(clock.instant(), ZONE);
    if (clock.instant().atZone(ZONE).getHour() < 8) {
      return;
    }
    BackupSettings settings = settings();
    String period =
        settings.getFrequency() == Frequency.WEEKLY
            ? today.get(IsoFields.WEEK_BASED_YEAR) + "-S" + today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
            : today.getYear() + "-" + today.getMonthValue();
    String title = "Recordatorio " + label(settings.getFrequency()) + ": genera el respaldo completo";
    String last = lastSuccessful().map(r -> "El último respaldo guardado es del " + DAY.format(r.getSavedAt()) + ".").orElse("Todavía no se ha guardado ningún respaldo.");
    String body = last + " Este aviso es solo un recordatorio: el respaldo se genera en Configuración.";
    String key = "backup-reminder:" + period;
    UUID responsible = settings.getResponsibleUserId();
    if (responsible != null && candidates().stream().anyMatch(u -> u.id().equals(responsible))) {
      alerts.notifyUser(responsible, "BACKUP", title, body, "/configuracion", key, true);
    } else {
      // Sin responsable, o si ya no está activo: que el recordatorio no se pierda.
      alerts.notifyRoles(Set.of("ADMINISTRATOR"), "BACKUP", title, body, "/configuracion", key, true);
    }
  }

  /** Pone al día lo que quedó a medias por un reinicio y lo que ya no está en el disco. */
  private void reconcile() {
    for (BackupRun run : runs.findByStatusIn(List.of(Status.RUNNING, Status.READY))) {
      if (run.getStatus() == Status.RUNNING) {
        if (!isRunning(run.getId())) {
          run.failed("El servidor se reinició antes de terminar el respaldo.", clock.instant());
          runs.save(run);
          deleteQuietly(fileOf(run.getId()));
        }
      } else if (!Files.isRegularFile(fileOf(run.getId())) || olderThanKeep(run)) {
        run.expired();
        runs.save(run);
        deleteQuietly(fileOf(run.getId()));
      }
    }
    for (BackupRun run : runs.findTop10ByOrderByRequestedAtDesc()) {
      if (run.getStatus() == Status.SAVED && olderThanKeep(run)) {
        deleteQuietly(fileOf(run.getId()));
      }
    }
  }

  private synchronized boolean isRunning(UUID id) {
    return id.equals(running);
  }

  private boolean olderThanKeep(BackupRun run) {
    return run.getCompletedAt() != null && run.getCompletedAt().plus(KEEP_FILE).isBefore(clock.instant());
  }

  private BackupRun get(UUID id) {
    return runs.findById(id).orElseThrow(() -> new NotFoundException("Respaldo", id));
  }

  private Path fileOf(UUID id) {
    return workDir.resolve(id + ".c21backup");
  }

  private static void deleteQuietly(Path file) {
    try {
      Files.deleteIfExists(file);
    } catch (IOException e) {
      log.warn("No se pudo borrar {}: {}", file, e.getMessage());
    }
  }

  private void log(UUID backupId, String action, String detail, Actor actor) {
    logs.save(new BackupLog(backupId, action, detail, actor, clock.instant()));
  }
}
