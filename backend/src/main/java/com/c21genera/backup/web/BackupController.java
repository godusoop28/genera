package com.c21genera.backup.web;

import com.c21genera.backup.application.BackupService;
import com.c21genera.backup.domain.BackupLog;
import com.c21genera.backup.domain.BackupRun;
import com.c21genera.backup.domain.BackupSettings;
import com.c21genera.identity.CurrentUser;
import com.c21genera.shared.domain.NotFoundException;
import com.c21genera.shared.events.Actor;
import com.c21genera.shared.storage.SignedFileLinks;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Control de Cambios #58: respaldo completo. */
@RestController
public class BackupController {

  private static final String BASE = "/api/v1/internal/backups";
  private static final String CAN = "hasAuthority('BACKUP_MANAGE')";
  /** Solo para empezar la descarga; una vez iniciada puede tardar lo que tarde. */
  private static final Duration LINK_TTL = Duration.ofMinutes(2);

  private final BackupService service;
  private final SignedFileLinks links;

  public BackupController(BackupService service, SignedFileLinks links) {
    this.service = service;
    this.links = links;
  }

  public record RunResponse(
      UUID id, BackupRun.Status status, String requestedByName, Instant requestedAt, Instant completedAt, Instant savedAt, Long sizeBytes, String sha256,
      Integer tableCount, Long rowCount, Integer fileCount, Integer missingCount, String error, boolean fileAvailable) {}

  public record LogResponse(String action, String detail, String actorName, Instant createdAt) {

    static LogResponse from(BackupLog l) {
      return new LogResponse(l.getAction(), l.getDetail(), l.getActorName(), l.getCreatedAt());
    }
  }

  public record PersonResponse(UUID id, String name) {}

  public record BackupsResponse(
      Instant lastSuccessfulAt,
      BackupSettings.Frequency frequency,
      UUID responsibleUserId,
      int minPasswordLength,
      List<PersonResponse> candidates,
      List<RunResponse> runs,
      List<LogResponse> history) {}

  public record StartRequest(String password) {}

  public record SettingsRequest(BackupSettings.Frequency frequency, UUID responsibleUserId) {}

  /** confirmedByClient: el navegador avisará si el archivo quedó bien escrito; si no, cuenta al entregarlo completo. */
  public record LinkRequest(boolean confirmedByClient) {}

  public record LinkResponse(String url, String filename) {}

  @GetMapping(BASE)
  @PreAuthorize(CAN)
  public BackupsResponse get() {
    List<BackupRun> recent = service.recent();
    BackupSettings settings = service.settings();
    return new BackupsResponse(
        service.lastSuccessful().map(BackupRun::getSavedAt).orElse(null),
        settings.getFrequency(),
        settings.getResponsibleUserId(),
        BackupService.MIN_PASSWORD,
        service.candidates().stream().map(u -> new PersonResponse(u.id(), u.name())).toList(),
        recent.stream().map(this::toResponse).toList(),
        service.history().stream().map(LogResponse::from).toList());
  }

  @PostMapping(BASE)
  @PreAuthorize(CAN)
  @ResponseStatus(HttpStatus.ACCEPTED)
  public RunResponse start(@RequestBody StartRequest request, @AuthenticationPrincipal Jwt jwt) {
    return toResponse(service.start(request.password(), actor(jwt)));
  }

  @PutMapping(BASE + "/settings")
  @PreAuthorize(CAN)
  public BackupsResponse changeSettings(@RequestBody SettingsRequest request, @AuthenticationPrincipal Jwt jwt) {
    service.changeSettings(request.frequency(), request.responsibleUserId(), actor(jwt));
    return get();
  }

  @PostMapping(BASE + "/{id}/link")
  @PreAuthorize(CAN)
  public LinkResponse link(@PathVariable UUID id, @RequestBody LinkRequest request, @AuthenticationPrincipal Jwt jwt) {
    Actor actor = actor(jwt);
    service.requestDownload(id, actor);
    String payload = "backup|" + id + "|" + (request.confirmedByClient() ? "client" : "server") + "|" + actor.userId() + "|" + actor.name();
    String url = links.linkFor(payload, LINK_TTL).toString().replace("/api/v1/public/files/", "/api/v1/public/backups/");
    return new LinkResponse(url, service.download(id).filename());
  }

  @PostMapping(BASE + "/{id}/saved")
  @PreAuthorize(CAN)
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void saved(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
    service.saved(id, "Guardó el respaldo en su equipo", actor(jwt));
  }

  @PostMapping(BASE + "/{id}/save-failed")
  @PreAuthorize(CAN)
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void saveFailed(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
    service.saveFailed(id, actor(jwt));
  }

  /** La liga firmada es la autorización: dura 2 minutos y solo la recibe quien tiene el permiso. */
  @GetMapping("/api/v1/public/backups/{token}")
  public void download(@PathVariable String token, HttpServletResponse response) throws IOException {
    String[] parts = links.verify(token).map(p -> p.split("\\|", 5)).filter(p -> p.length == 5 && p[0].equals("backup")).orElseThrow(BackupController::expired);
    UUID id = UUID.fromString(parts[1]);
    BackupService.Download download = service.download(id);
    response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
    response.setContentLengthLong(download.run().getSizeBytes());
    response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(download.filename()).build().toString());
    response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
    // Directo y no como StreamingResponseBody: ese modo se corta a los 30 s y un respaldo tarda más.
    // Si la persona cancela o se cae la red, copy lanza IOException y no se marca como guardado.
    Files.copy(download.file(), response.getOutputStream());
    response.flushBuffer();
    if (parts[2].equals("server")) {
      service.saved(id, "Descargó el respaldo completo con el navegador", Actor.staff(UUID.fromString(parts[3]), parts[4], null));
    }
  }

  private static NotFoundException expired() {
    return new NotFoundException("La liga de descarga venció; vuelve a pulsar Guardar respaldo.");
  }

  private RunResponse toResponse(BackupRun r) {
    return new RunResponse(
        r.getId(), r.getStatus(), r.getRequestedByName(), r.getRequestedAt(), r.getCompletedAt(), r.getSavedAt(), r.getSizeBytes(), r.getSha256(),
        r.getTableCount(), r.getRowCount(), r.getFileCount(), r.getMissingCount(), r.getError(), service.fileAvailable(r));
  }

  private static Actor actor(Jwt jwt) {
    return CurrentUser.from(jwt).toActor();
  }
}
