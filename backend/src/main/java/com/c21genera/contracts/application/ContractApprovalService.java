package com.c21genera.contracts.application;

import com.c21genera.contracts.domain.ApprovalKind;
import com.c21genera.contracts.domain.ContractApprovalEvent;
import com.c21genera.contracts.domain.ContractApprovalEvent.Action;
import com.c21genera.contracts.domain.ContractApprovalEvent.Scope;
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
import com.c21genera.shared.events.ContractEvents.ContractApprovalRecorded;
import com.c21genera.shared.events.ContractEvents.ContractApproverAssigned;
import com.c21genera.shared.events.DocumentEvents.CustomDocumentDeleted;
import com.c21genera.shared.events.DocumentEvents.DocumentApplicabilityChanged;
import com.c21genera.shared.events.DocumentEvents.DocumentFileMoved;
import com.c21genera.shared.events.DocumentEvents.DocumentFileRemoved;
import com.c21genera.shared.events.DocumentEvents.DocumentFollowUpChanged;
import com.c21genera.shared.events.DocumentEvents.DocumentReviewed;
import com.c21genera.shared.events.DocumentEvents.DocumentVersionUploaded;
import com.c21genera.shared.events.DocumentEvents.RequiredDocumentsReopened;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Control de Cambios #60: dos vistos buenos independientes (documentos y contrato) antes de
 * descargar el contrato o enviarlo a firma.
 *
 * <p>Cada uno lo da solo la cuenta asignada, para lo que tiene a la vista: el de documentos vale
 * para ese conjunto de archivos (huella) y el del contrato para esa versión. Si algo cambia, deja
 * de valer: se compara en el momento de usarlo, así que no depende de que un aviso llegue a tiempo.
 *
 * <p>No sustituye la autorización de inconsistencias (CC#17) ni toca los contratos firmados fuera
 * del sistema (CC#20), que se siguen pudiendo cargar y nunca se muestran como aprobados aquí.
 */
@Service
@Transactional
public class ContractApprovalService {

  private static final int MAX_NOTE = 1000;
  private static final int MIN_RETURN_NOTE = 10;

  public enum Status {
    PENDING_REVIEW,
    NEEDS_CORRECTIONS,
    APPROVED
  }

  /**
   * requested: ya se pidió la revisión (no es un visto bueno). token: huella de lo que se está
   * viendo; hay que mandarla al aprobar para no aprobar algo que cambió mientras se revisaba.
   * last: el paso que explica el estado. unavailableReason: por qué todavía no se puede revisar.
   */
  public record ApprovalView(
      ApprovalKind kind,
      Status status,
      boolean requested,
      UUID approverId,
      String approverName,
      UUID contractId,
      Integer contractVersion,
      String token,
      List<String> items,
      ContractApprovalEvent last,
      String unavailableReason) {}

  public record Approvals(ApprovalView documents, ApprovalView contract, List<ContractApprovalEvent> history) {

    public boolean cleared() {
      return documents.status() == Status.APPROVED && contract.status() == Status.APPROVED;
    }
  }

  private final ContractApprovalEventRepository history;
  private final ContractApproverRepository approvers;
  private final ContractGenerationRepository contracts;
  private final DocumentsApi documentsApi;
  private final ExpedienteLifecycleApi expedienteApi;
  private final UserDirectory users;
  private final StaffAlerts alerts;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public ContractApprovalService(
      ContractApprovalEventRepository history,
      ContractApproverRepository approvers,
      ContractGenerationRepository contracts,
      DocumentsApi documentsApi,
      ExpedienteLifecycleApi expedienteApi,
      UserDirectory users,
      StaffAlerts alerts,
      ApplicationEventPublisher events,
      Clock clock) {
    this.history = history;
    this.approvers = approvers;
    this.contracts = contracts;
    this.documentsApi = documentsApi;
    this.expedienteApi = expedienteApi;
    this.users = users;
    this.alerts = alerts;
    this.events = events;
    this.clock = clock;
  }

  // --- Consulta ---------------------------------------------------------

  @Transactional(readOnly = true)
  public Approvals of(UUID expedienteId) {
    List<ContractApprovalEvent> steps = history.findByExpedienteIdOrderByCreatedAtDesc(expedienteId);
    return new Approvals(documentsView(expedienteId, steps), contractView(currentContract(expedienteId).orElse(null), steps), steps);
  }

  private ApprovalView documentsView(UUID expedienteId, List<ContractApprovalEvent> steps) {
    DocumentSet set = documentSet(expedienteId);
    ContractApprovalEvent last = steps.stream().filter(e -> e.getKind() == ApprovalKind.DOCUMENTS).findFirst().orElse(null);
    Status status = statusOf(last);
    if (status == Status.APPROVED && !set.fingerprint().equals(last.getReviewedFingerprint())) {
      status = Status.PENDING_REVIEW;
    }
    return view(ApprovalKind.DOCUMENTS, status, last, null, set.fingerprint(), set.items(), set.blocker());
  }

  private ApprovalView contractView(ContractGeneration contract, List<ContractApprovalEvent> steps) {
    if (contract == null) {
      return view(
          ApprovalKind.CONTRACT, Status.PENDING_REVIEW, null, null, null, List.of(),
          "Todavía no hay una versión para firma del contrato (un borrador no se aprueba).");
    }
    ContractApprovalEvent last =
        steps.stream().filter(e -> e.getKind() == ApprovalKind.CONTRACT && contract.getId().equals(e.getContractGenerationId())).findFirst().orElse(null);
    return view(
        ApprovalKind.CONTRACT, statusOf(last), last, contract, contract.getDocumentSha256(),
        List.of("Contrato versión " + contract.getVersionNumber()), null);
  }

  private ApprovalView view(
      ApprovalKind kind, Status status, ContractApprovalEvent last, ContractGeneration contract, String token, List<String> items, String unavailable) {
    Optional<ContractApprover> approver = approvers.findById(kind);
    return new ApprovalView(
        kind,
        status,
        status == Status.PENDING_REVIEW && last != null && last.getAction() == Action.REQUESTED,
        approver.map(ContractApprover::getUserId).orElse(null),
        approver.map(ContractApprover::getUserName).orElse(null),
        contract == null ? null : contract.getId(),
        contract == null ? null : contract.getVersionNumber(),
        token,
        items,
        last,
        unavailable);
  }

  private static Status statusOf(ContractApprovalEvent last) {
    if (last == null) {
      return Status.PENDING_REVIEW;
    }
    return switch (last.getAction()) {
      case APPROVED -> Status.APPROVED;
      case RETURNED -> Status.NEEDS_CORRECTIONS;
      case REQUESTED, INVALIDATED -> Status.PENDING_REVIEW;
    };
  }

  /** La versión para firma vigente (nunca un borrador ni una sin efecto). */
  private Optional<ContractGeneration> currentContract(UUID expedienteId) {
    return contracts.findByExpedienteIdOrderByVersionNumberDesc(expedienteId).stream()
        .filter(c -> !c.isDraft() && c.getStatus() != ContractGenerationStatus.SUPERSEDED)
        .findFirst();
  }

  // --- Candado ----------------------------------------------------------

  /**
   * Por qué no se puede descargar o preparar para firma esta versión; vacío = se puede. Los
   * borradores (marcados "no listo para firma", CC#53) y lo ya firmado no pasan por aquí.
   */
  @Transactional(readOnly = true)
  public Optional<String> blockReason(ContractGeneration contract) {
    if (contract.isDraft() || contract.getStatus() == ContractGenerationStatus.SIGNED || contract.getStatus() == ContractGenerationStatus.DELIVERED) {
      return Optional.empty();
    }
    if (contract.getStatus() == ContractGenerationStatus.SUPERSEDED) {
      // Sin efecto: solo queda como histórico consultable si en su momento sí salió a firma.
      return contract.getReleasedAt() != null
          ? Optional.empty()
          : Optional.of("Esta versión quedó sin efecto antes de enviarse a firma; no se puede descargar.");
    }
    List<ContractApprovalEvent> steps = history.findByExpedienteIdOrderByCreatedAtDesc(contract.getExpedienteId());
    List<String> missing =
        Stream.of(documentsView(contract.getExpedienteId(), steps), contractView(contract, steps))
            .filter(v -> v.status() != Status.APPROVED)
            .map(ContractApprovalService::describeMissing)
            .toList();
    return missing.isEmpty() ? Optional.empty() : Optional.of("Falta " + String.join(" y ", missing) + ".");
  }

  private static String describeMissing(ApprovalView v) {
    String who = v.approverName() == null ? "sin responsable asignado: lo elige el administrador en Configuración" : "corresponde a " + v.approverName();
    return "el visto bueno de " + v.kind().label() + " (" + who + (v.status() == Status.NEEDS_CORRECTIONS ? "; pidió correcciones" : "") + ")";
  }

  @Transactional(readOnly = true)
  public void ensureCleared(ContractGeneration contract) {
    blockReason(contract)
        .ifPresent(
            reason -> {
              throw new ConflictException("CONTRACT_APPROVALS_MISSING", reason);
            });
  }

  // --- Acciones ---------------------------------------------------------

  public Approvals request(UUID expedienteId, ApprovalKind kind, String note, Actor actor) {
    ApprovalView current = viewOf(expedienteId, kind);
    if (current.approverId() == null) {
      throw new UnprocessableException(
          "APPROVER_NOT_ASSIGNED", "Nadie tiene asignado el visto bueno de " + kind.label() + ". El administrador lo asigna en Configuración.");
    }
    ensureReviewable(current);
    if (current.status() == Status.APPROVED) {
      throw new ConflictException("ALREADY_APPROVED", "El visto bueno de " + kind.label() + " ya está dado y sigue vigente.");
    }
    if (current.requested()) {
      throw new ConflictException("ALREADY_REQUESTED", "La revisión ya está solicitada a " + current.approverName() + ".");
    }
    String cleaned = cleanNote(note);
    record(expedienteId, current, Action.REQUESTED, cleaned, actor);
    String folio = expedienteApi.getSummary(expedienteId).folio();
    alerts.notifyUser(
        current.approverId(),
        "CONTRACT_APPROVAL",
        "Revisión solicitada: " + what(current) + " (" + folio + ")",
        actor.name() + " pide tu visto bueno de " + what(current) + " del expediente " + folio + "." + (cleaned == null ? "" : " Nota: " + cleaned),
        link(expedienteId),
        null,
        true);
    return of(expedienteId);
  }

  /** token: lo que el responsable tenía a la vista (ver {@link ApprovalView}). */
  public Approvals approve(UUID expedienteId, ApprovalKind kind, String token, String note, Actor actor) {
    ApprovalView current = requireApprover(expedienteId, kind, token, actor);
    if (current.status() == Status.APPROVED) {
      throw new ConflictException("ALREADY_APPROVED", "Ya diste este visto bueno y sigue vigente.");
    }
    record(expedienteId, current, Action.APPROVED, cleanNote(note), actor);
    notifyTeam(expedienteId, "Visto bueno de " + what(current), actor.name() + " dio su visto bueno de " + what(current) + ".", actor);
    return of(expedienteId);
  }

  public Approvals returnForCorrections(UUID expedienteId, ApprovalKind kind, String token, String note, Actor actor) {
    ApprovalView current = requireApprover(expedienteId, kind, token, actor);
    String cleaned = cleanNote(note);
    if (cleaned == null || cleaned.length() < MIN_RETURN_NOTE) {
      throw new UnprocessableException("NOTE_REQUIRED", "Explica qué hay que corregir (al menos " + MIN_RETURN_NOTE + " caracteres).");
    }
    record(expedienteId, current, Action.RETURNED, cleaned, actor);
    notifyTeam(
        expedienteId,
        "Requiere correcciones: " + what(current),
        actor.name() + " pidió correcciones de " + what(current) + ": " + cleaned + "\n\nCorrige y vuelve a solicitar la revisión.",
        actor);
    return of(expedienteId);
  }

  private ApprovalView requireApprover(UUID expedienteId, ApprovalKind kind, String token, Actor actor) {
    ApprovalView current = viewOf(expedienteId, kind);
    // También si es administrador: nadie puede dar el visto bueno de otra persona.
    if (current.approverId() == null || !current.approverId().equals(actor.userId())) {
      throw new AccessDeniedException("Solo la cuenta asignada puede dar este visto bueno.");
    }
    ensureReviewable(current);
    if (token == null || !token.equals(current.token())) {
      throw new ConflictException(
          "REVIEWED_CONTENT_CHANGED", "Lo que estabas revisando cambió. Vuelve a cargar la página y revisa la versión actual.");
    }
    return current;
  }

  private static void ensureReviewable(ApprovalView v) {
    if (v.unavailableReason() != null) {
      throw new UnprocessableException("NOT_READY_FOR_REVIEW", v.unavailableReason());
    }
  }

  private ApprovalView viewOf(UUID expedienteId, ApprovalKind kind) {
    Approvals all = of(expedienteId);
    return kind == ApprovalKind.DOCUMENTS ? all.documents() : all.contract();
  }

  /** La versión aprobada se reemplazó: queda en el historial que ese visto bueno ya no vale. Se llama antes de dejarla sin efecto. */
  void contractSuperseded(ContractGeneration contract, String reason, Actor actor) {
    if (contract.isDraft()) {
      return;
    }
    ApprovalView v = contractView(contract, history.findByExpedienteIdOrderByCreatedAtDesc(contract.getExpedienteId()));
    if (v.status() == Status.APPROVED) {
      record(contract.getExpedienteId(), v, Action.INVALIDATED, truncate(reason), actor);
      notifyTeam(
          contract.getExpedienteId(),
          "Visto bueno sin efecto: " + what(v),
          "El visto bueno de " + what(v) + " dejó de valer. " + reason + ". Hay que solicitar la revisión de la versión nueva.",
          null);
    }
  }

  // --- Cambios en documentos --------------------------------------------

  @ApplicationModuleListener
  void on(DocumentVersionUploaded e) {
    documentsChanged(e.expedienteId(), "Se cargó un archivo", e.actor());
  }

  @ApplicationModuleListener
  void on(DocumentReviewed e) {
    documentsChanged(e.expedienteId(), "Cambió la revisión de un documento", e.actor());
  }

  @ApplicationModuleListener
  void on(DocumentApplicabilityChanged e) {
    documentsChanged(e.expedienteId(), "Cambió si un documento aplica", e.actor());
  }

  @ApplicationModuleListener
  void on(DocumentFileMoved e) {
    documentsChanged(e.expedienteId(), "Se cambió el tipo de un documento", e.actor());
  }

  @ApplicationModuleListener
  void on(DocumentFileRemoved e) {
    documentsChanged(e.expedienteId(), "Se eliminó el archivo de " + e.name(), e.actor());
  }

  @ApplicationModuleListener
  void on(CustomDocumentDeleted e) {
    documentsChanged(e.expedienteId(), "Se quitó el documento " + e.name(), e.actor());
  }

  @ApplicationModuleListener
  void on(DocumentFollowUpChanged e) {
    documentsChanged(e.expedienteId(), "Cambió el documento " + e.name(), e.actor());
  }

  @ApplicationModuleListener
  void on(RequiredDocumentsReopened e) {
    documentsChanged(e.expedienteId(), "Cambiaron los documentos obligatorios", Actor.system());
  }

  /** Solo deja constancia y avisa: el candado compara la huella por su cuenta (ver documentsView). */
  private void documentsChanged(UUID expedienteId, String reason, Actor actor) {
    List<ContractApprovalEvent> steps = history.findByExpedienteIdOrderByCreatedAtDesc(expedienteId);
    ContractApprovalEvent last = steps.stream().filter(e -> e.getKind() == ApprovalKind.DOCUMENTS).findFirst().orElse(null);
    if (last == null || last.getAction() != Action.APPROVED) {
      return;
    }
    ApprovalView now = documentsView(expedienteId, steps);
    if (now.status() == Status.APPROVED) {
      return; // El cambio no toca nada de lo revisado.
    }
    record(expedienteId, now, Action.INVALIDATED, truncate(reason), actor == null ? Actor.system() : actor);
    notifyTeam(
        expedienteId,
        "Visto bueno sin efecto: documentos",
        reason + " después del visto bueno de documentos: hay que volver a solicitar la revisión.",
        null);
  }

  // --- Responsables -----------------------------------------------------

  @Transactional(readOnly = true)
  public List<ContractApprover> approvers() {
    return approvers.findAll();
  }

  /** Personal que puede recibir una facultad: los asesores solo ven sus expedientes, así que no aplican. */
  @Transactional(readOnly = true)
  public List<StaffMember> candidates() {
    return users.activeStaff().stream().filter(u -> !"ADVISOR".equals(u.roleCode())).sorted(Comparator.comparing(StaffMember::name)).toList();
  }

  public ContractApprover assign(ApprovalKind kind, UUID userId, Actor actor) {
    StaffMember member =
        candidates().stream()
            .filter(u -> u.id().equals(userId))
            .findFirst()
            .orElseThrow(() -> new UnprocessableException("APPROVER_INVALID", "Elige una cuenta activa que pueda consultar todos los expedientes."));
    for (ApprovalKind other : ApprovalKind.values()) {
      if (other != kind && approvers.findById(other).filter(a -> a.getUserId().equals(userId)).isPresent()) {
        throw new ConflictException(
            "APPROVER_REPEATED", "Los dos vistos buenos son independientes: " + member.name() + " ya tiene el de " + other.label() + ".");
      }
    }
    ContractApprover approver = approvers.findById(kind).orElseGet(() -> new ContractApprover(kind));
    approver.assign(member.id(), member.name(), actor, clock.instant());
    events.publishEvent(new ContractApproverAssigned(kind.label(), member.id(), member.name(), actor));
    return approvers.save(approver);
  }

  // ---------------------------------------------------------------------

  private record DocumentSet(String fingerprint, List<String> items, String blocker) {}

  /**
   * Lo que cubre el visto bueno de documentos: cada obligatorio (con su archivo y cómo quedó
   * resuelto) y cada opcional con archivo. El contrato firmado que se sube al final no cuenta.
   */
  private DocumentSet documentSet(UUID expedienteId) {
    List<RequirementStatusView> covered =
        documentsApi.requirementStatusOf(expedienteId).stream()
            .filter(d -> d.type() != DocumentTypeCode.SIGNED_CONTRACT)
            .filter(d -> d.required() || d.currentVersionId() != null)
            .sorted(Comparator.comparing(RequirementStatusView::documentId))
            .toList();
    String canonical =
        covered.stream()
            .map(d -> String.join("|", d.documentId().toString(), d.type().name(), String.valueOf(d.currentVersionId()), d.displayName(), resolutionOf(d)))
            .collect(Collectors.joining("\n"));
    List<String> open = covered.stream().filter(d -> "OPEN".equals(resolutionOf(d))).map(RequirementStatusView::displayName).toList();
    String blocker =
        covered.isEmpty()
            ? "El expediente todavía no tiene documentos que revisar."
            : open.isEmpty() ? null : "Faltan documentos obligatorios por resolver: " + String.join(", ", open) + ".";
    return new DocumentSet(
        ContractService.sha256(canonical.getBytes(StandardCharsets.UTF_8)),
        covered.stream().map(d -> d.displayName() + " — " + resolutionLabel(d)).toList(),
        blocker);
  }

  /** Solo lo que importa para el visto bueno: pasar un opcional de "cargado" a "aceptado" no lo invalida. */
  private static String resolutionOf(RequirementStatusView d) {
    if ("NOT_APPLICABLE".equals(d.status())) {
      return "NOT_APPLICABLE";
    }
    boolean refused = "RETURNED".equals(d.status()) || "REJECTED".equals(d.status());
    if (!d.required()) {
      return refused ? d.status() : "OPTIONAL";
    }
    return "ACCEPTED".equals(d.status()) ? "ACCEPTED" : d.exception() ? "EXCEPTION" : "OPEN";
  }

  private static String resolutionLabel(RequirementStatusView d) {
    return switch (d.status()) {
      case "ACCEPTED" -> "aceptado";
      case "NOT_APPLICABLE" -> "no aplica";
      case "RETURNED" -> "devuelto";
      case "REJECTED" -> "rechazado";
      default -> d.exception() ? "excepción o entrega posterior" : d.currentVersionId() != null ? "cargado, sin aceptar" : "sin cargar";
    };
  }

  private void record(UUID expedienteId, ApprovalView reviewed, Action action, String note, Actor actor) {
    history.saveAndFlush(
        new ContractApprovalEvent(
            expedienteId, reviewed.kind(), action, new Scope(reviewed.contractId(), reviewed.contractVersion(), reviewed.token(), reviewed.items()), note,
            actor, clock.instant()));
    events.publishEvent(new ContractApprovalRecorded(expedienteId, reviewed.kind().label(), action.name(), reviewed.contractVersion(), note, actor));
  }

  /** Al asesor del expediente y a quien pidió la última revisión (sin avisarle a quien hizo la acción). */
  private void notifyTeam(UUID expedienteId, String title, String body, Actor author) {
    ExpedienteSummary summary = expedienteApi.getSummary(expedienteId);
    List<UUID> recipients = new ArrayList<>();
    if (summary.assignedAdvisorId() != null) {
      recipients.add(summary.assignedAdvisorId());
    }
    history.findByExpedienteIdOrderByCreatedAtDesc(expedienteId).stream()
        .filter(e -> e.getAction() == Action.REQUESTED && e.getActorUserId() != null)
        .findFirst()
        .ifPresent(e -> recipients.add(e.getActorUserId()));
    recipients.stream()
        .distinct()
        .filter(id -> author == null || !id.equals(author.userId()))
        .forEach(id -> alerts.notifyUser(id, "CONTRACT_APPROVAL", title + " (" + summary.folio() + ")", body, link(expedienteId), null, false));
  }

  private static String what(ApprovalView v) {
    return v.kind() == ApprovalKind.DOCUMENTS ? "documentos" : "contrato versión " + v.contractVersion();
  }

  private static String link(UUID expedienteId) {
    return "/expedientes/" + expedienteId;
  }

  private static String cleanNote(String note) {
    String cleaned = note == null || note.isBlank() ? null : note.strip();
    if (cleaned != null && cleaned.length() > MAX_NOTE) {
      throw new UnprocessableException("NOTE_TOO_LONG", "La nota puede tener hasta " + MAX_NOTE + " caracteres.");
    }
    return cleaned;
  }

  private static String truncate(String value) {
    return value == null || value.length() <= MAX_NOTE ? value : value.substring(0, MAX_NOTE);
  }
}
