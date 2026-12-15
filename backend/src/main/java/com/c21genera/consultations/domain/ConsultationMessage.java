package com.c21genera.consultations.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Pregunta de un directivo sobre los documentos de un expediente, o la respuesta de la IA. */
@Entity
@Table(name = "document_ai_message")
public class ConsultationMessage {

  public enum Role {
    USER,
    ASSISTANT
  }

  public enum Status {
    /** Todavía se están preparando los archivos. */
    QUEUED,
    /** La IA está respondiendo. */
    PENDING,
    DONE,
    FAILED
  }

  @Id private UUID id;

  @Column(nullable = false)
  private UUID expedienteId;

  @Column(nullable = false)
  private UUID userId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private Role role;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private Status status;

  private String content;
  private String documents;

  @Column(length = 120)
  private String aiResponseId;

  private String aiFileIds;
  private String error;

  @Column(nullable = false)
  private Instant createdAt;

  private Instant completedAt;

  protected ConsultationMessage() {}

  private ConsultationMessage(UUID expedienteId, UUID userId, Role role, Status status, List<String> documents, Instant now) {
    this.id = UUID.randomUUID();
    this.expedienteId = expedienteId;
    this.userId = userId;
    this.role = role;
    this.status = status;
    this.documents = String.join("\n", documents);
    this.createdAt = now;
  }

  public static ConsultationMessage question(UUID expedienteId, UUID userId, String text, List<String> documents, Instant now) {
    ConsultationMessage m = new ConsultationMessage(expedienteId, userId, Role.USER, Status.DONE, documents, now);
    m.content = text;
    m.completedAt = now;
    return m;
  }

  public static ConsultationMessage queuedAnswer(UUID expedienteId, UUID userId, List<String> documents, Instant now) {
    return new ConsultationMessage(expedienteId, userId, Role.ASSISTANT, Status.QUEUED, documents, now);
  }

  /** Se guardan conforme se suben, para poder borrarlas aunque algo falle a la mitad. */
  public void filesUploaded(List<String> fileIds) {
    this.aiFileIds = fileIds.isEmpty() ? null : String.join("\n", fileIds);
  }

  public void submitted(String responseId) {
    this.aiResponseId = responseId;
    this.status = Status.PENDING;
  }

  public void answered(String text, Instant now) {
    this.status = Status.DONE;
    this.content = text;
    this.completedAt = now;
  }

  public void failed(String reason, Instant now) {
    this.status = Status.FAILED;
    this.error = reason != null && reason.length() > 1000 ? reason.substring(0, 1000) : reason;
    this.completedAt = now;
  }

  public void aiCopiesDeleted() {
    this.aiFileIds = null;
    this.aiResponseId = null;
  }

  public boolean isOpen() {
    return status == Status.QUEUED || status == Status.PENDING;
  }

  public List<String> fileIds() {
    return lines(aiFileIds);
  }

  public List<String> documentList() {
    return lines(documents);
  }

  private static List<String> lines(String value) {
    return value == null || value.isBlank() ? List.of() : List.of(value.split("\n"));
  }

  public UUID getId() {
    return id;
  }

  public UUID getExpedienteId() {
    return expedienteId;
  }

  public Role getRole() {
    return role;
  }

  public Status getStatus() {
    return status;
  }

  public String getContent() {
    return content;
  }

  public String getAiResponseId() {
    return aiResponseId;
  }

  public String getError() {
    return error;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}
