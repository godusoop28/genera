package com.c21genera.documents.web;

import com.c21genera.documents.application.DocumentPrintService;
import com.c21genera.documents.application.DocumentService;
import com.c21genera.documents.application.DocumentViewer;
import com.c21genera.documents.domain.DocumentPrintAttempt;
import com.c21genera.documents.domain.DocumentPrintRequest;
import com.c21genera.identity.CurrentUser;
import com.c21genera.shared.security.ExpedienteAccessPolicy;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Control de Cambios #55: imprimir con marca de agua (sin descarga) y pedir que imprima el administrador. */
@RestController
@PreAuthorize("hasAnyAuthority('EXPEDIENT_VIEW_ALL', 'EXPEDIENT_VIEW_OWN')")
public class DocumentPrintController {

  private final DocumentPrintService prints;
  private final DocumentViewer viewer;
  private final DocumentService documents;
  private final ExpedienteAccessPolicy accessPolicy;

  public DocumentPrintController(
      DocumentPrintService prints, DocumentViewer viewer, DocumentService documents, ExpedienteAccessPolicy accessPolicy) {
    this.prints = prints;
    this.viewer = viewer;
    this.documents = documents;
    this.accessPolicy = accessPolicy;
  }

  public record PrintResponse(UUID id, int pageCount, Instant startedAt) {}

  /** Registra el intento y devuelve con qué pedir las páginas ya marcadas. */
  @PostMapping("/api/v1/internal/document-versions/{versionId}/print")
  @ResponseStatus(HttpStatus.CREATED)
  public PrintResponse start(@PathVariable UUID versionId, @AuthenticationPrincipal Jwt jwt) {
    CurrentUser user = requireVersion(versionId, jwt);
    DocumentPrintService.Started started = prints.start(versionId, user.email(), user.toActor());
    return new PrintResponse(started.attempt().getId(), started.pageCount(), started.attempt().getStartedAt());
  }

  @GetMapping(value = "/api/v1/internal/document-prints/{printId}/pages/{pageNumber}", produces = MediaType.IMAGE_JPEG_VALUE)
  public ResponseEntity<byte[]> page(@PathVariable UUID printId, @PathVariable int pageNumber, @AuthenticationPrincipal Jwt jwt) {
    DocumentPrintAttempt attempt = prints.usableAttempt(printId, CurrentUser.from(jwt).id());
    requireExpediente(attempt.getExpedienteId(), jwt);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
        .contentType(MediaType.IMAGE_JPEG)
        .body(viewer.printPage(attempt.getDocumentVersionId(), pageNumber, attempt.getUserIdentity(), attempt.getStartedAt()));
  }

  public record PrintRequestBody(String note) {}

  public record DecisionBody(boolean authorized, String note) {}

  public record PrintRequestResponse(
      UUID id,
      UUID documentId,
      UUID documentVersionId,
      String documentName,
      DocumentPrintRequest.Status status,
      String note,
      String requestedByName,
      Instant requestedAt,
      String decidedByName,
      Instant decidedAt,
      String decisionNote) {

    static PrintRequestResponse from(DocumentPrintRequest r) {
      return new PrintRequestResponse(
          r.getId(), r.getDocumentId(), r.getDocumentVersionId(), r.getDocumentName(), r.getStatus(), r.getNote(), r.getRequestedByName(),
          r.getRequestedAt(), r.getDecidedByName(), r.getDecidedAt(), r.getDecisionNote());
    }
  }

  /** El asesor pide que el administrador lo imprima directamente; no le da descarga. */
  @PostMapping("/api/v1/internal/document-versions/{versionId}/print-requests")
  @ResponseStatus(HttpStatus.CREATED)
  public PrintRequestResponse request(
      @PathVariable UUID versionId, @RequestBody(required = false) PrintRequestBody body, @AuthenticationPrincipal Jwt jwt) {
    CurrentUser user = requireVersion(versionId, jwt);
    return PrintRequestResponse.from(prints.request(versionId, body == null ? null : body.note(), user.toActor()));
  }

  @GetMapping("/api/v1/internal/expedientes/{expedienteId}/print-requests")
  public List<PrintRequestResponse> list(@PathVariable UUID expedienteId, @AuthenticationPrincipal Jwt jwt) {
    requireExpediente(expedienteId, jwt);
    return prints.requestsOf(expedienteId).stream().map(PrintRequestResponse::from).toList();
  }

  @PostMapping("/api/v1/internal/print-requests/{requestId}/decision")
  @PreAuthorize("hasAuthority('DOCUMENT_PRINT_AUTHORIZE')")
  public PrintRequestResponse decide(@PathVariable UUID requestId, @RequestBody DecisionBody body, @AuthenticationPrincipal Jwt jwt) {
    CurrentUser user = requireExpediente(prints.getRequest(requestId).getExpedienteId(), jwt);
    return PrintRequestResponse.from(prints.decide(requestId, body.authorized(), body.note(), user.toActor()));
  }

  private CurrentUser requireVersion(UUID versionId, Jwt jwt) {
    return requireExpediente(documents.get(documents.getVersion(versionId).getDocumentId()).getExpedienteId(), jwt);
  }

  private CurrentUser requireExpediente(UUID expedienteId, Jwt jwt) {
    CurrentUser user = CurrentUser.from(jwt);
    accessPolicy.requireAccess(expedienteId, user.id(), user.permissions());
    return user;
  }
}
