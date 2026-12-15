package com.c21genera.contracts.web;

import com.c21genera.contracts.application.ContractApprovalService;
import com.c21genera.contracts.application.ContractApprovalService.ApprovalView;
import com.c21genera.contracts.application.ContractApprovalService.Approvals;
import com.c21genera.contracts.domain.ApprovalKind;
import com.c21genera.contracts.domain.ContractApprovalEvent;
import com.c21genera.contracts.domain.ContractApprover;
import com.c21genera.identity.CurrentUser;
import com.c21genera.shared.security.ExpedienteAccessPolicy;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Control de Cambios #60: vistos buenos de documentos y contrato, y quién los da. */
@RestController
@PreAuthorize("hasAnyAuthority('EXPEDIENT_VIEW_ALL', 'EXPEDIENT_VIEW_OWN')")
public class ContractApprovalController {

  private final ContractApprovalService approvals;
  private final ExpedienteAccessPolicy accessPolicy;

  public ContractApprovalController(ContractApprovalService approvals, ExpedienteAccessPolicy accessPolicy) {
    this.approvals = approvals;
    this.accessPolicy = accessPolicy;
  }

  public record StepResponse(
      UUID id, ApprovalKind kind, ContractApprovalEvent.Action action, Integer contractVersion, List<String> items, String note, String actorName,
      Instant createdAt) {

    static StepResponse from(ContractApprovalEvent e) {
      return new StepResponse(
          e.getId(), e.getKind(), e.getAction(), e.getContractVersion(), e.reviewedItemList(), e.getNote(), e.getActorName(), e.getCreatedAt());
    }
  }

  /** mine: si quien consulta es la persona que puede dar este visto bueno. */
  public record ApprovalResponse(
      ApprovalKind kind,
      ContractApprovalService.Status status,
      boolean requested,
      String approverName,
      boolean mine,
      UUID contractId,
      Integer contractVersion,
      String token,
      List<String> items,
      StepResponse last,
      String unavailableReason) {

    static ApprovalResponse from(ApprovalView v, CurrentUser user) {
      return new ApprovalResponse(
          v.kind(), v.status(), v.requested(), v.approverName(), user.id().equals(v.approverId()), v.contractId(), v.contractVersion(), v.token(),
          v.items(), v.last() == null ? null : StepResponse.from(v.last()), v.unavailableReason());
    }
  }

  public record ApprovalsResponse(ApprovalResponse documents, ApprovalResponse contract, boolean cleared, List<StepResponse> history) {}

  public record ActionRequest(String token, String note) {}

  @GetMapping("/api/v1/internal/expedientes/{expedienteId}/approvals")
  public ApprovalsResponse get(@PathVariable UUID expedienteId, @AuthenticationPrincipal Jwt jwt) {
    CurrentUser user = requireExpediente(expedienteId, jwt);
    return toResponse(approvals.of(expedienteId), user);
  }

  /** Solicitar la revisión no es un visto bueno. */
  @PostMapping("/api/v1/internal/expedientes/{expedienteId}/approvals/{kind}/request")
  @PreAuthorize("hasAnyAuthority('CONTRACT_GENERATE', 'CONTRACT_PREPARE', 'DOCUMENT_UPLOAD')")
  public ApprovalsResponse request(
      @PathVariable UUID expedienteId, @PathVariable ApprovalKind kind, @RequestBody ActionRequest body, @AuthenticationPrincipal Jwt jwt) {
    CurrentUser user = requireExpediente(expedienteId, jwt);
    return toResponse(approvals.request(expedienteId, kind, body.note(), user.toActor()), user);
  }

  /** La cuenta se valida en el servicio: solo la asignada, sin importar el rol. */
  @PostMapping("/api/v1/internal/expedientes/{expedienteId}/approvals/{kind}/approve")
  public ApprovalsResponse approve(
      @PathVariable UUID expedienteId, @PathVariable ApprovalKind kind, @RequestBody ActionRequest body, @AuthenticationPrincipal Jwt jwt) {
    CurrentUser user = requireExpediente(expedienteId, jwt);
    return toResponse(approvals.approve(expedienteId, kind, body.token(), body.note(), user.toActor()), user);
  }

  @PostMapping("/api/v1/internal/expedientes/{expedienteId}/approvals/{kind}/return")
  public ApprovalsResponse returnForCorrections(
      @PathVariable UUID expedienteId, @PathVariable ApprovalKind kind, @RequestBody ActionRequest body, @AuthenticationPrincipal Jwt jwt) {
    CurrentUser user = requireExpediente(expedienteId, jwt);
    return toResponse(approvals.returnForCorrections(expedienteId, kind, body.token(), body.note(), user.toActor()), user);
  }

  public record ApproverResponse(ApprovalKind kind, UUID userId, String userName, String assignedByName, Instant assignedAt) {

    static ApproverResponse from(ContractApprover a) {
      return new ApproverResponse(a.getKind(), a.getUserId(), a.getUserName(), a.getAssignedByName(), a.getAssignedAt());
    }
  }

  public record CandidateResponse(UUID id, String name, String email) {}

  public record ApproversResponse(List<ApproverResponse> approvers, List<CandidateResponse> candidates) {}

  public record AssignRequest(UUID userId) {}

  @GetMapping("/api/v1/internal/contract-approvers")
  @PreAuthorize("hasAuthority('CONTRACT_APPROVER_ASSIGN')")
  public ApproversResponse approvers() {
    return new ApproversResponse(
        approvals.approvers().stream().map(ApproverResponse::from).toList(),
        approvals.candidates().stream().map(c -> new CandidateResponse(c.id(), c.name(), c.email())).toList());
  }

  @PutMapping("/api/v1/internal/contract-approvers/{kind}")
  @PreAuthorize("hasAuthority('CONTRACT_APPROVER_ASSIGN')")
  public ApproversResponse assign(@PathVariable ApprovalKind kind, @RequestBody AssignRequest body, @AuthenticationPrincipal Jwt jwt) {
    approvals.assign(kind, body.userId(), CurrentUser.from(jwt).toActor());
    return approvers();
  }

  private static ApprovalsResponse toResponse(Approvals a, CurrentUser user) {
    return new ApprovalsResponse(
        ApprovalResponse.from(a.documents(), user),
        ApprovalResponse.from(a.contract(), user),
        a.cleared(),
        a.history().stream().map(StepResponse::from).toList());
  }

  private CurrentUser requireExpediente(UUID expedienteId, Jwt jwt) {
    CurrentUser user = CurrentUser.from(jwt);
    accessPolicy.requireAccess(expedienteId, user.id(), user.permissions());
    return user;
  }
}
