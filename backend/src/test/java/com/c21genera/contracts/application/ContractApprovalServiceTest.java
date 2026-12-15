package com.c21genera.contracts.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.c21genera.contracts.application.ContractApprovalService.Status;
import com.c21genera.contracts.domain.ApprovalKind;
import com.c21genera.contracts.domain.ContractApprovalEvent;
import com.c21genera.contracts.domain.ContractApprovalEvent.Action;
import com.c21genera.contracts.domain.ContractApprover;
import com.c21genera.contracts.domain.ContractGeneration;
import com.c21genera.contracts.domain.ContractGenerationStatus;
import com.c21genera.contracts.infrastructure.ContractApprovalEventRepository;
import com.c21genera.contracts.infrastructure.ContractApproverRepository;
import com.c21genera.contracts.infrastructure.ContractGenerationRepository;
import com.c21genera.documents.DocumentsApi;
import com.c21genera.documents.DocumentsApi.RequirementStatusView;
import com.c21genera.expedientes.ExpedienteLifecycleApi;
import com.c21genera.expedientes.ExpedienteSummary;
import com.c21genera.identity.UserDirectory;
import com.c21genera.identity.UserDirectory.StaffMember;
import com.c21genera.notifications.StaffAlerts;
import com.c21genera.shared.domain.ConflictException;
import com.c21genera.shared.domain.DocumentTypeCode;
import com.c21genera.shared.domain.UnprocessableException;
import com.c21genera.shared.events.Actor;
import com.c21genera.shared.events.DocumentEvents.RequiredDocumentsReopened;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

/** Control de Cambios #60. */
class ContractApprovalServiceTest {

  private static final ApprovalKind DOCS = ApprovalKind.DOCUMENTS;
  private static final ApprovalKind CONTRACT = ApprovalKind.CONTRACT;

  private final UUID expediente = UUID.randomUUID();
  private final UUID advisorId = UUID.randomUUID();
  private final Actor carmen = Actor.staff(UUID.randomUUID(), "Carmen", "DIRECTOR");
  private final Actor jorge = Actor.staff(UUID.randomUUID(), "Jorge Jurado", "ADMINISTRATOR");
  private final Actor advisor = Actor.staff(advisorId, "Asesor", "ADVISOR");

  private final List<ContractApprovalEvent> steps = new ArrayList<>();
  private final Map<ApprovalKind, ContractApprover> assigned = new HashMap<>();
  private final DocumentsApi documents = mock(DocumentsApi.class);
  private final StaffAlerts alerts = mock(StaffAlerts.class);
  private final ContractGenerationRepository contracts = mock(ContractGenerationRepository.class);
  private final ContractGeneration contract = contract(false, ContractGenerationStatus.GENERATED);
  private ContractApprovalService service;

  @BeforeEach
  void setUp() {
    ContractApprovalEventRepository history = mock(ContractApprovalEventRepository.class);
    when(history.saveAndFlush(any()))
        .thenAnswer(
            inv -> {
              steps.addFirst(inv.getArgument(0));
              return inv.getArgument(0);
            });
    when(history.findByExpedienteIdOrderByCreatedAtDesc(expediente)).thenAnswer(inv -> List.copyOf(steps));
    ContractApproverRepository approvers = mock(ContractApproverRepository.class);
    when(approvers.findById(any())).thenAnswer(inv -> Optional.ofNullable(assigned.get(inv.<ApprovalKind>getArgument(0))));
    when(approvers.save(any()))
        .thenAnswer(
            inv -> {
              ContractApprover a = inv.getArgument(0);
              assigned.put(a.getKind(), a);
              return a;
            });
    when(contracts.findByExpedienteIdOrderByVersionNumberDesc(expediente)).thenReturn(List.of(contract));
    ExpedienteLifecycleApi expedientes = mock(ExpedienteLifecycleApi.class);
    ExpedienteSummary summary =
        new ExpedienteSummary(expediente, "EXP-1", "Cliente", null, null, null, null, false, null, null, null, null, advisorId, List.of(), null);
    when(expedientes.getSummary(expediente)).thenReturn(summary);
    UserDirectory users = mock(UserDirectory.class);
    when(users.activeStaff())
        .thenReturn(
            List.of(
                new StaffMember(carmen.userId(), "Carmen", "c@x", "DIRECTOR"),
                new StaffMember(jorge.userId(), "Jorge Jurado", "j@x", "ADMINISTRATOR"),
                new StaffMember(advisorId, "Asesor", "a@x", "ADVISOR")));
    service =
        new ContractApprovalService(
            history, approvers, contracts, documents, expedientes, users, alerts, event -> {}, Clock.fixed(Instant.parse("2026-12-14T18:00:00Z"), ZoneOffset.UTC));
    service.assign(DOCS, carmen.userId(), jorge);
    service.assign(CONTRACT, jorge.userId(), jorge);
    documentsAre(doc("ACCEPTED", true, UUID.randomUUID()));
  }

  @Test
  void bothApprovalsAreRequiredAndEachBelongsToItsOwnAccount() {
    assertThat(service.blockReason(contract)).hasValueSatisfying(r -> assertThat(r).contains("documentos (corresponde a Carmen)", "contrato (corresponde a Jorge Jurado)"));
    // Ni el administrador puede dar el visto bueno que no le toca.
    assertThatThrownBy(() -> service.approve(expediente, DOCS, token(DOCS), null, jorge)).isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> service.approve(expediente, CONTRACT, token(CONTRACT), null, carmen)).isInstanceOf(AccessDeniedException.class);

    service.approve(expediente, DOCS, token(DOCS), null, carmen);
    assertThat(service.blockReason(contract)).hasValueSatisfying(r -> assertThat(r).contains("Jorge Jurado").doesNotContain("Carmen"));
    service.approve(expediente, CONTRACT, token(CONTRACT), null, jorge);
    assertThatCode(() -> service.ensureCleared(contract)).doesNotThrowAnyException();
    assertThat(steps.getLast().reviewedItemList()).containsExactly("Escritura — aceptado");
    assertThat(steps.getFirst().getContractVersion()).isEqualTo(3);
  }

  @Test
  void aRequestIsNotAnApproval() {
    service.request(expediente, DOCS, "Listo", advisor);
    verify(alerts).notifyUser(eq(carmen.userId()), any(), any(), any(), any(), any(), eq(true));
    assertThat(service.of(expediente).documents().status()).isEqualTo(Status.PENDING_REVIEW);
    assertThat(service.of(expediente).documents().requested()).isTrue();
    assertThatThrownBy(() -> service.request(expediente, DOCS, null, advisor)).isInstanceOf(ConflictException.class);
  }

  @Test
  void returningNeedsANoteAndBlocks() {
    assertThatThrownBy(() -> service.returnForCorrections(expediente, CONTRACT, token(CONTRACT), "no", jorge)).isInstanceOf(UnprocessableException.class);
    service.returnForCorrections(expediente, CONTRACT, token(CONTRACT), "Corrige la comisión pactada", jorge);
    assertThat(service.of(expediente).contract().status()).isEqualTo(Status.NEEDS_CORRECTIONS);
    verify(alerts).notifyUser(eq(advisorId), any(), any(), any(), any(), any(), anyBoolean());
  }

  @Test
  void aNewFileInvalidatesOnlyTheDocumentsApprovalImmediately() {
    approveBoth();
    String reviewed = token(DOCS);
    documentsAre(doc("ACCEPTED", true, UUID.randomUUID()));
    // Antes de que llegue ningún aviso ya está bloqueado.
    assertThat(service.blockReason(contract)).hasValueSatisfying(r -> assertThat(r).contains("documentos").doesNotContain("contrato ("));
    service.on(new RequiredDocumentsReopened(expediente));
    assertThat(steps.getFirst().getAction()).isEqualTo(Action.INVALIDATED);
    assertThat(steps).anyMatch(s -> s.getKind() == DOCS && s.getAction() == Action.APPROVED);
    // Lo que se tenía a la vista ya no es lo actual.
    assertThatThrownBy(() -> service.approve(expediente, DOCS, reviewed, null, carmen))
        .isInstanceOf(ConflictException.class)
        .hasMessageContaining("cambió");
  }

  @Test
  void acceptingAnOptionalDocumentDoesNotInvalidate() {
    RequirementStatusView required = doc("ACCEPTED", true, UUID.randomUUID());
    UUID optional = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    documentsAre(required, view(optional, "UPLOADED", false, version));
    approveBoth();
    documentsAre(required, view(optional, "ACCEPTED", false, version));
    assertThat(service.blockReason(contract)).isEmpty();
  }

  @Test
  void unresolvedRequiredDocumentsCannotBeApproved() {
    documentsAre(doc("UPLOADED", true, UUID.randomUUID()));
    assertThatThrownBy(() -> service.approve(expediente, DOCS, token(DOCS), null, carmen)).isInstanceOf(UnprocessableException.class).hasMessageContaining("Escritura");
  }

  @Test
  void draftsAndSignedAreNeverBlockedButUnreleasedSupersededIs() {
    assertThat(service.blockReason(contract(true, ContractGenerationStatus.DRAFT_INCOMPLETE))).isEmpty();
    assertThat(service.blockReason(contract(false, ContractGenerationStatus.SIGNED))).isEmpty();
    assertThat(service.blockReason(contract(false, ContractGenerationStatus.SUPERSEDED))).isPresent();
  }

  @Test
  void replacingAnApprovedVersionKeepsHistoryAndNeedsANewApproval() {
    approveBoth();
    service.contractSuperseded(contract, "Se generó la versión 4 del contrato", advisor);
    assertThat(steps.getFirst().getAction()).isEqualTo(Action.INVALIDATED);
    ContractGeneration next = contract(false, ContractGenerationStatus.GENERATED);
    assertThat(service.blockReason(next)).hasValueSatisfying(r -> assertThat(r).contains("Jorge Jurado"));
  }

  @Test
  void approversAreTwoDifferentNonAdvisorAccounts() {
    assertThatThrownBy(() -> service.assign(DOCS, jorge.userId(), jorge)).isInstanceOf(ConflictException.class);
    assertThatThrownBy(() -> service.assign(DOCS, advisorId, jorge)).isInstanceOf(UnprocessableException.class);
  }

  @Test
  void withoutAssignedApproverItStaysBlocked() {
    assigned.clear();
    assertThat(service.blockReason(contract)).hasValueSatisfying(r -> assertThat(r).contains("sin responsable asignado"));
    assertThatThrownBy(() -> service.request(expediente, DOCS, null, advisor)).isInstanceOf(UnprocessableException.class);
    assertThatThrownBy(() -> service.approve(expediente, DOCS, token(DOCS), null, carmen)).isInstanceOf(AccessDeniedException.class);
  }

  private void approveBoth() {
    service.approve(expediente, DOCS, token(DOCS), null, carmen);
    service.approve(expediente, CONTRACT, token(CONTRACT), null, jorge);
  }

  private String token(ApprovalKind kind) {
    var all = service.of(expediente);
    return kind == DOCS ? all.documents().token() : all.contract().token();
  }

  private void documentsAre(RequirementStatusView... views) {
    when(documents.requirementStatusOf(expediente)).thenReturn(List.of(views));
  }

  private static RequirementStatusView doc(String status, boolean required, UUID version) {
    return view(new UUID(1, 1), status, required, version);
  }

  private static RequirementStatusView view(UUID id, String status, boolean required, UUID version) {
    return new RequirementStatusView(id, DocumentTypeCode.DEED, null, required, status, version, "Escritura", false, false);
  }

  private ContractGeneration contract(boolean draft, ContractGenerationStatus status) {
    ContractGeneration c = mock(ContractGeneration.class);
    UUID id = UUID.randomUUID();
    when(c.getId()).thenReturn(id);
    when(c.getExpedienteId()).thenReturn(expediente);
    when(c.getVersionNumber()).thenReturn(3);
    when(c.getDocumentSha256()).thenReturn("sha-" + id);
    when(c.getStatus()).thenReturn(status);
    when(c.isDraft()).thenReturn(draft);
    return c;
  }
}
