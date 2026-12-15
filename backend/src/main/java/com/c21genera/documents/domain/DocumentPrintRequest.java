package com.c21genera.documents.domain;

import com.c21genera.shared.domain.ConflictException;
import com.c21genera.shared.events.Actor;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Control de Cambios #55: un asesor pide que el administrador imprima el documento. Autorizarla
 * nunca le da descarga al asesor: quien imprime es el administrador, desde su propia cuenta.
 */
@Entity
@Table(name = "document_print_request")
public class DocumentPrintRequest {

  public enum Status {
    PENDING,
    AUTHORIZED,
    DECLINED
  }

  @Id private UUID id;

  @Column(nullable = false)
  private UUID expedienteId;

  @Column(nullable = false)
  private UUID documentId;

  @Column(nullable = false)
  private UUID documentVersionId;

  @Column(nullable = false, length = 200)
  private String documentName;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private Status status;

  @Column(length = 1000)
  private String note;

  @Column(nullable = false)
  private UUID requestedBy;

  @Column(length = 160)
  private String requestedByName;

  @Column(nullable = false)
  private Instant requestedAt;

  private UUID decidedBy;

  @Column(length = 160)
  private String decidedByName;

  private Instant decidedAt;

  @Column(length = 1000)
  private String decisionNote;

  protected DocumentPrintRequest() {}

  public DocumentPrintRequest(Document document, UUID versionId, String note, Actor actor, Instant when) {
    this.id = UUID.randomUUID();
    this.expedienteId = document.getExpedienteId();
    this.documentId = document.getId();
    this.documentVersionId = versionId;
    this.documentName = document.displayName();
    this.status = Status.PENDING;
    this.note = note;
    this.requestedBy = actor.userId();
    this.requestedByName = actor.name();
    this.requestedAt = when;
  }

  public void decide(boolean authorized, String note, Actor actor, Instant when) {
    if (status != Status.PENDING) {
      throw new ConflictException("PRINT_REQUEST_DECIDED", "Esta solicitud ya la respondió " + decidedByName + ".");
    }
    if (requestedBy.equals(actor.userId())) {
      throw new ConflictException("PRINT_REQUEST_OWN", "No puedes responder tu propia solicitud.");
    }
    this.status = authorized ? Status.AUTHORIZED : Status.DECLINED;
    this.decisionNote = note;
    this.decidedBy = actor.userId();
    this.decidedByName = actor.name();
    this.decidedAt = when;
  }

  public UUID getId() {
    return id;
  }

  public UUID getExpedienteId() {
    return expedienteId;
  }

  public UUID getDocumentId() {
    return documentId;
  }

  public UUID getDocumentVersionId() {
    return documentVersionId;
  }

  public String getDocumentName() {
    return documentName;
  }

  public Status getStatus() {
    return status;
  }

  public String getNote() {
    return note;
  }

  public UUID getRequestedBy() {
    return requestedBy;
  }

  public String getRequestedByName() {
    return requestedByName;
  }

  public Instant getRequestedAt() {
    return requestedAt;
  }

  public String getDecidedByName() {
    return decidedByName;
  }

  public Instant getDecidedAt() {
    return decidedAt;
  }

  public String getDecisionNote() {
    return decisionNote;
  }
}
