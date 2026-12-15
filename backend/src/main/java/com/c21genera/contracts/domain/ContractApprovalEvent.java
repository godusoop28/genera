package com.c21genera.contracts.domain;

import com.c21genera.shared.events.Actor;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Control de Cambios #60: un paso del visto bueno. Es historial: nunca se edita ni se borra, y el
 * estado vigente sale del último paso. Nunca guarda contraseñas.
 */
@Entity
@Table(name = "contract_approval_event")
public class ContractApprovalEvent {

  public enum Action {
    REQUESTED,
    APPROVED,
    RETURNED,
    /** Cambió lo que se había aprobado: el visto bueno deja de valer, pero se conserva en el historial. */
    INVALIDATED
  }

  /** Qué se revisó. contract solo aplica al visto bueno del contrato. */
  public record Scope(UUID contractId, Integer contractVersion, String fingerprint, List<String> items) {}

  @Id private UUID id;

  @Column(nullable = false)
  private UUID expedienteId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private ApprovalKind kind;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private Action action;

  private UUID contractGenerationId;
  private Integer contractVersion;

  @Column(length = 64)
  private String reviewedFingerprint;

  private String reviewedItems;

  @Column(length = 1000)
  private String note;

  private UUID actorUserId;

  @Column(length = 160)
  private String actorName;

  @Column(nullable = false)
  private Instant createdAt;

  protected ContractApprovalEvent() {}

  public ContractApprovalEvent(UUID expedienteId, ApprovalKind kind, Action action, Scope scope, String note, Actor actor, Instant when) {
    this.id = UUID.randomUUID();
    this.expedienteId = expedienteId;
    this.kind = kind;
    this.action = action;
    this.contractGenerationId = scope.contractId();
    this.contractVersion = scope.contractVersion();
    this.reviewedFingerprint = scope.fingerprint();
    this.reviewedItems = scope.items().isEmpty() ? null : String.join("\n", scope.items());
    this.note = note;
    this.actorUserId = actor.userId();
    this.actorName = actor.name();
    this.createdAt = when;
  }

  public UUID getId() {
    return id;
  }

  public ApprovalKind getKind() {
    return kind;
  }

  public Action getAction() {
    return action;
  }

  public UUID getContractGenerationId() {
    return contractGenerationId;
  }

  public Integer getContractVersion() {
    return contractVersion;
  }

  public String getReviewedFingerprint() {
    return reviewedFingerprint;
  }

  public List<String> reviewedItemList() {
    return reviewedItems == null ? List.of() : List.of(reviewedItems.split("\n"));
  }

  public String getNote() {
    return note;
  }

  public UUID getActorUserId() {
    return actorUserId;
  }

  public String getActorName() {
    return actorName;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}
