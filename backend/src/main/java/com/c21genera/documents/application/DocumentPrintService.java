package com.c21genera.documents.application;

import com.c21genera.documents.domain.Document;
import com.c21genera.documents.domain.DocumentPrintAttempt;
import com.c21genera.documents.domain.DocumentPrintRequest;
import com.c21genera.documents.domain.DocumentVersion;
import com.c21genera.documents.infrastructure.DocumentPrintAttemptRepository;
import com.c21genera.documents.infrastructure.DocumentPrintRequestRepository;
import com.c21genera.shared.domain.ConflictException;
import com.c21genera.shared.domain.NotFoundException;
import com.c21genera.shared.domain.UnprocessableException;
import com.c21genera.shared.events.Actor;
import com.c21genera.shared.events.DocumentEvents.DocumentPrintRequestDecided;
import com.c21genera.shared.events.DocumentEvents.DocumentPrintRequested;
import com.c21genera.shared.events.DocumentEvents.DocumentPrintStarted;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Control de Cambios #55: imprimir con marca de agua. El navegador recibe las páginas como
 * imágenes ya marcadas (nunca el archivo) y abre su ventana de impresión. Se guarda el intento;
 * no se puede saber si se imprimió, se canceló o se guardó como PDF.
 */
@Service
@Transactional
public class DocumentPrintService {

  private static final int MAX_NOTE = 1000;

  private final DocumentService documents;
  private final DocumentViewer viewer;
  private final DocumentPrintAttemptRepository attempts;
  private final DocumentPrintRequestRepository requests;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public DocumentPrintService(
      DocumentService documents,
      DocumentViewer viewer,
      DocumentPrintAttemptRepository attempts,
      DocumentPrintRequestRepository requests,
      ApplicationEventPublisher events,
      Clock clock) {
    this.documents = documents;
    this.viewer = viewer;
    this.attempts = attempts;
    this.requests = requests;
    this.events = events;
    this.clock = clock;
  }

  public record Started(DocumentPrintAttempt attempt, int pageCount) {}

  public Started start(UUID versionId, String email, Actor actor) {
    Document document = documentOf(versionId);
    int pageCount = viewer.info(versionId).pageCount();
    String name = actor.name() == null || actor.name().isBlank() ? "Personal C21 Genera" : actor.name();
    String identity = email == null || email.isBlank() ? name : name + " (" + email + ")";
    DocumentPrintAttempt attempt = attempts.save(new DocumentPrintAttempt(document, versionId, actor.userId(), identity, clock.instant()));
    events.publishEvent(new DocumentPrintStarted(document.getExpedienteId(), document.getId(), versionId, document.displayName(), actor));
    return new Started(attempt, pageCount);
  }

  @Transactional(readOnly = true)
  public DocumentPrintAttempt usableAttempt(UUID attemptId, UUID userId) {
    return attempts
        .findById(attemptId)
        .filter(a -> a.isUsableBy(userId, clock.instant()))
        .orElseThrow(() -> new NotFoundException("Esta impresión ya no está disponible; vuelve a presionar Imprimir."));
  }

  public DocumentPrintRequest request(UUID versionId, String note, Actor actor) {
    Document document = documentOf(versionId);
    if (requests.existsByDocumentVersionIdAndRequestedByAndStatus(versionId, actor.userId(), DocumentPrintRequest.Status.PENDING)) {
      throw new ConflictException("PRINT_REQUEST_PENDING", "Ya pediste que se imprima este documento; falta que lo respondan.");
    }
    DocumentPrintRequest request = requests.save(new DocumentPrintRequest(document, versionId, clean(note), actor, clock.instant()));
    events.publishEvent(
        new DocumentPrintRequested(document.getExpedienteId(), request.getId(), document.getId(), document.displayName(), request.getNote(), actor));
    return request;
  }

  public DocumentPrintRequest decide(UUID requestId, boolean authorized, String note, Actor actor) {
    DocumentPrintRequest request = getRequest(requestId);
    request.decide(authorized, clean(note), actor, clock.instant());
    events.publishEvent(
        new DocumentPrintRequestDecided(
            request.getExpedienteId(), requestId, request.getDocumentId(), request.getDocumentName(), authorized, request.getDecisionNote(),
            request.getRequestedBy(), actor));
    return request;
  }

  @Transactional(readOnly = true)
  public DocumentPrintRequest getRequest(UUID requestId) {
    return requests.findById(requestId).orElseThrow(() -> new NotFoundException("Solicitud de impresión", requestId));
  }

  @Transactional(readOnly = true)
  public List<DocumentPrintRequest> requestsOf(UUID expedienteId) {
    return requests.findByExpedienteIdOrderByRequestedAtDesc(expedienteId);
  }

  private Document documentOf(UUID versionId) {
    DocumentVersion version = documents.getVersion(versionId);
    return documents.get(version.getDocumentId());
  }

  private static String clean(String note) {
    String cleaned = note == null || note.isBlank() ? null : note.strip();
    if (cleaned != null && cleaned.length() > MAX_NOTE) {
      throw new UnprocessableException("NOTE_TOO_LONG", "La nota puede tener hasta " + MAX_NOTE + " caracteres.");
    }
    return cleaned;
  }
}
