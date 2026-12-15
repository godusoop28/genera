package com.c21genera.contracts.domain;

import com.c21genera.shared.events.Actor;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** La única cuenta que puede dar cada visto bueno. Sin suplentes ni excepciones automáticas. */
@Entity
@Table(name = "contract_approver")
public class ContractApprover {

  @Id
  @Enumerated(EnumType.STRING)
  @Column(length = 16)
  private ApprovalKind kind;

  @Column(nullable = false)
  private UUID userId;

  @Column(nullable = false, length = 160)
  private String userName;

  private UUID assignedByUserId;

  @Column(length = 160)
  private String assignedByName;

  @Column(nullable = false)
  private Instant assignedAt;

  protected ContractApprover() {}

  public ContractApprover(ApprovalKind kind) {
    this.kind = kind;
  }

  public void assign(UUID userId, String userName, Actor by, Instant when) {
    this.userId = userId;
    this.userName = userName;
    this.assignedByUserId = by.userId();
    this.assignedByName = by.name();
    this.assignedAt = when;
  }

  public ApprovalKind getKind() {
    return kind;
  }

  public UUID getUserId() {
    return userId;
  }

  public String getUserName() {
    return userName;
  }

  public String getAssignedByName() {
    return assignedByName;
  }

  public Instant getAssignedAt() {
    return assignedAt;
  }
}
