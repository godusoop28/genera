package com.c21genera.shared.events;

import java.util.UUID;

/** Eventos de integración publicados por contracts. */
public final class ContractEvents {

  private ContractEvents() {}

  /** draft=true: borrador INCOMPLETO, bloqueado para firma. */
  public record ContractGenerated(UUID expedienteId, UUID contractId, int versionNumber, boolean draft, Actor actor) {}

  /** Control de Cambios #60: con los dos vistos buenos, se crearon las ligas de firma de esta versión. */
  public record ContractSentToSignature(UUID expedienteId, UUID contractId, int versionNumber, Actor actor) {}

  /**
   * Un paso de los vistos buenos. kind: "documentos" o "contrato"; action: REQUESTED, APPROVED,
   * RETURNED o INVALIDATED; contractVersion: null en el de documentos.
   */
  public record ContractApprovalRecorded(UUID expedienteId, String kind, String action, Integer contractVersion, String note, Actor actor) {}

  /** El administrador cambió quién da un visto bueno. */
  public record ContractApproverAssigned(String kind, UUID userId, String userName, Actor actor) {}

  /** La versión dejó de ser válida (se corrigieron datos o se generó una versión nueva); sus firmas pendientes se anulan. */
  public record ContractSuperseded(UUID expedienteId, UUID contractId, int versionNumber, String reason, Actor actor) {}

  /** Una de las partes firmó. method: ELECTRONIC_SIMPLE o AUTOGRAPH_SCAN. */
  public record ContractSignatureRecorded(
      UUID expedienteId, UUID contractId, int versionNumber, String signerName, String signerCapacity, String method, Actor actor) {}

  /** Todas las partes firmaron: expedientes avanza a CONTRACT_SIGNED y closing abre el seguimiento posterior a la firma. */
  public record ContractFullySigned(UUID expedienteId, UUID contractId, int versionNumber, String documentSha256) {}

  /** Control de Cambios #20: se subió el contrato firmado fuera del sistema (DOCUSIGN o PHYSICAL). */
  public record SignedContractUploaded(UUID expedienteId, UUID documentId, String signatureMethod, boolean historical, Actor actor) {}

  public record ContractDelivered(UUID expedienteId, UUID contractId, int versionNumber, String method, Actor actor) {}
}
