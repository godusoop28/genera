package com.c21genera.documents.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Control de Cambios #55: alguien inició una impresión. No significa que la hoja haya salido de la impresora. */
@Entity
@Table(name = "document_print_attempt")
public class DocumentPrintAttempt {

  /** Tiempo para preparar todas las páginas; después hay que iniciar otra impresión (con su propio registro). */
  public static final Duration VALID_FOR = Duration.ofMinutes(30);

  @Id private UUID id;

  @Column(nullable = false)
  private UUID expedienteId;

  @Column(nullable = false)
  private UUID documentId;

  @Column(nullable = false)
  private UUID documentVersionId;

  @Column(nullable = false, length = 200)
  private String documentName;

  @Column(nullable = false)
  private UUID userId;

  @Column(nullable = false, length = 320)
  private String userIdentity;

  @Column(nullable = false)
  private Instant startedAt;

  protected DocumentPrintAttempt() {}

  public DocumentPrintAttempt(Document document, UUID versionId, UUID userId, String userIdentity, Instant startedAt) {
    this.id = UUID.randomUUID();
    this.expedienteId = document.getExpedienteId();
    this.documentId = document.getId();
    this.documentVersionId = versionId;
    this.documentName = document.displayName();
    this.userId = userId;
    this.userIdentity = userIdentity;
    this.startedAt = startedAt;
  }

  /** Las páginas solo se entregan a quien inició esta impresión y mientras está vigente. */
  public boolean isUsableBy(UUID user, Instant now) {
    return userId.equals(user) && now.isBefore(startedAt.plus(VALID_FOR));
  }

  public UUID getId() {
    return id;
  }

  public UUID getExpedienteId() {
    return expedienteId;
  }

  public UUID getDocumentVersionId() {
    return documentVersionId;
  }

  public String getUserIdentity() {
    return userIdentity;
  }

  public Instant getStartedAt() {
    return startedAt;
  }
}
