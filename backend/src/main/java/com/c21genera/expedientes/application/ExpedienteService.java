package com.c21genera.expedientes.application;

import com.c21genera.expedientes.AccreditationType;
import com.c21genera.expedientes.CivilStatus;
import com.c21genera.expedientes.ExpedienteLifecycleApi;
import com.c21genera.expedientes.ExpedienteStatus;
import com.c21genera.expedientes.ExpedienteSummary.ParticipantView;
import com.c21genera.expedientes.ExpedienteSummary;
import com.c21genera.expedientes.IdDocumentType;
import com.c21genera.expedientes.LegalDetails;
import com.c21genera.expedientes.OperationType;
import com.c21genera.expedientes.MaritalRegime;
import com.c21genera.expedientes.PersonType;
import com.c21genera.expedientes.PropertyCaseType;
import com.c21genera.expedientes.PropertyLegalStatus;
import com.c21genera.expedientes.SignerCharacter;
import com.c21genera.expedientes.domain.ClientNameKey;
import com.c21genera.expedientes.domain.DocumentRequirementPolicy;
import com.c21genera.expedientes.domain.Expediente;
import com.c21genera.expedientes.domain.ExpedienteChange;
import com.c21genera.expedientes.domain.ExpedienteParticipant;
import com.c21genera.expedientes.domain.ManualClientData.ManualClientDataUpdate;
import com.c21genera.expedientes.domain.ManualClientData;
import com.c21genera.expedientes.domain.ParticipantRole;
import com.c21genera.expedientes.infrastructure.ExpedienteChangeRepository;
import com.c21genera.expedientes.infrastructure.ExpedienteParticipantRepository;
import com.c21genera.expedientes.infrastructure.ExpedienteRepository;
import com.c21genera.expedientes.infrastructure.ManualClientDataRepository;
import com.c21genera.propertycatalog.PropertyCatalog;
import com.c21genera.shared.domain.ConflictException;
import com.c21genera.shared.domain.NotFoundException;
import com.c21genera.shared.domain.RequiredDocumentSpec;
import com.c21genera.shared.domain.ReviewDecision;
import com.c21genera.shared.domain.UnprocessableException;
import com.c21genera.shared.events.Actor;
import com.c21genera.shared.events.ClosingEvents.ClosingCompleted;
import com.c21genera.shared.events.ClosingEvents.ClosingReopened;
import com.c21genera.shared.events.DocumentEvents.AllRequiredDocumentsApproved;
import com.c21genera.shared.events.DocumentEvents.AllRequiredDocumentsUploaded;
import com.c21genera.shared.events.DocumentEvents.DocumentReviewed;
import com.c21genera.shared.events.DocumentEvents.ReceptionSigned;
import com.c21genera.shared.events.DocumentEvents.RequiredDocumentsReopened;
import com.c21genera.shared.events.ExpedienteEvents.DuplicateClientAuthorized;
import com.c21genera.shared.events.ExpedienteEvents.ExpedienteArchived;
import com.c21genera.shared.events.ExpedienteEvents.ExpedienteCreated;
import com.c21genera.shared.events.ExpedienteEvents.ExpedienteDataCorrected;
import com.c21genera.shared.events.ExpedienteEvents.ExpedienteRequirementsChanged;
import com.c21genera.shared.events.ExpedienteEvents.ExpedienteUnarchived;
import com.c21genera.shared.events.ExpedienteEvents.PrivacySignatureDeferred;
import com.c21genera.shared.events.ExpedienteEvents.PropertyAccepted;
import com.c21genera.shared.events.ExpedienteEvents.PropertyRejected;
import com.c21genera.shared.events.PrivacyEvents.PrivacyAccepted;
import com.c21genera.shared.events.PublicAccessEvents.PublicLinkGenerated;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class ExpedienteService implements ExpedienteLifecycleApi {

  private static final java.time.ZoneId MEXICO_CITY = java.time.ZoneId.of("America/Mexico_City");

  private final ExpedienteRepository expedienteRepository;
  private final ExpedienteParticipantRepository participantRepository;
  private final ManualClientDataRepository manualClientDataRepository;
  private final ExpedienteChangeRepository changeRepository;
  private final ApplicationEventPublisher events;
  private final ObjectMapper objectMapper;
  private final PropertyCatalog propertyCatalog;
  private final PropertyKeyService propertyKeys;
  private final Clock clock;

  public ExpedienteService(
      ExpedienteRepository expedienteRepository,
      ExpedienteParticipantRepository participantRepository,
      ManualClientDataRepository manualClientDataRepository,
      ExpedienteChangeRepository changeRepository,
      ApplicationEventPublisher events,
      ObjectMapper objectMapper,
      PropertyCatalog propertyCatalog,
      PropertyKeyService propertyKeys,
      Clock clock) {
    this.expedienteRepository = expedienteRepository;
    this.participantRepository = participantRepository;
    this.manualClientDataRepository = manualClientDataRepository;
    this.changeRepository = changeRepository;
    this.events = events;
    this.objectMapper = objectMapper;
    this.propertyCatalog = propertyCatalog;
    this.propertyKeys = propertyKeys;
    this.clock = clock;
  }

  public record ParticipantInput(ParticipantRole role, String fullName, ExpedienteParticipant.Details details) {}

  public record CreateExpedienteCommand(
      PersonType personType,
      boolean signedByAttorney,
      AccreditationType accreditationType,
      boolean condominiumRegime,
      // Control de Cambios #26: subcategoría del catálogo (obligatoria) y detalle si es "Otro".
      UUID propertySubtypeId,
      String propertyTypeDetail,
      OperationType operationType,
      PropertyLegalStatus declaredLegalStatus,
      String propertyAddress,
      String propertyReference,
      // Control de Cambios #24: obligatorio; el controlador ya verificó que es un asesor activo.
      UUID assignedAdvisorId,
      String assignedAdvisorName,
      List<ParticipantInput> participants,
      LegalDetails legalDetails,
      Actor actor,
      // Solo cuando el cliente ya tiene otro expediente en curso (ver findClientDuplicates).
      String duplicateAuthorizationReason,
      boolean canAuthorizeDuplicates) {}

  /** Expediente en curso de alguno de los titulares que se quieren dar de alta. */
  public record DuplicateMatch(Expediente expediente, String matchedName) {}

  private static final java.util.Set<ExpedienteStatus> FINISHED = java.util.EnumSet.of(ExpedienteStatus.CLOSED, ExpedienteStatus.PROPERTY_REJECTED);
  private static final int MIN_DUPLICATE_REASON_LENGTH = 15;

  /**
   * Revisión cliente 07/10: antes de dar de alta, ¿alguno de estos titulares ya
   * tiene un expediente en curso? Evita duplicar el mismo expediente; abrir otro
   * a propósito (otra propiedad) requiere autorización (ver create).
   */
  @Transactional(readOnly = true)
  public List<DuplicateMatch> findClientDuplicates(Collection<String> holderNames) {
    java.util.Map<String, String> wanted = new java.util.HashMap<>();
    for (String name : holderNames) {
      String key = ClientNameKey.of(name);
      if (!key.isEmpty()) {
        wanted.putIfAbsent(key, name.strip());
      }
    }
    if (wanted.isEmpty()) {
      return List.of();
    }
    java.util.Map<UUID, String> matched = new java.util.LinkedHashMap<>();
    for (Object[] row : participantRepository.findHolderNames(List.of(ParticipantRole.OWNER, ParticipantRole.CO_OWNER), FINISHED)) {
      String existingName = (String) row[1];
      if (wanted.containsKey(ClientNameKey.of(existingName))) {
        matched.putIfAbsent((UUID) row[0], existingName);
      }
    }
    return expedienteRepository.findAllById(matched.keySet()).stream()
        .sorted(java.util.Comparator.comparing(Expediente::getCreatedAt))
        .map(e -> new DuplicateMatch(e, matched.get(e.getId())))
        .toList();
  }

  public Expediente create(CreateExpedienteCommand command) {
    validateParticipants(command.personType(), command.signedByAttorney(), command.participants());
    List<DuplicateMatch> duplicates =
        findClientDuplicates(
            command.participants().stream()
                .filter(p -> p.role() == ParticipantRole.OWNER || p.role() == ParticipantRole.CO_OWNER)
                .map(ParticipantInput::fullName)
                .toList());
    List<String> existingFolios = duplicates.stream().map(d -> d.expediente().getFolio()).toList();
    String duplicateReason = blankToNull(command.duplicateAuthorizationReason());
    if (!duplicates.isEmpty()) {
      if (!command.canAuthorizeDuplicates()) {
        throw new ConflictException(
            "DUPLICATE_CLIENT",
            "Este cliente ya tiene un expediente en curso (" + String.join(", ", existingFolios) + "). Para abrir otro, p. ej. por otra propiedad,"
                + " se necesita la autorización de un administrador o director.");
      }
      if (duplicateReason == null || duplicateReason.length() < MIN_DUPLICATE_REASON_LENGTH) {
        throw new UnprocessableException(
            "DUPLICATE_AUTHORIZATION_REQUIRED",
            "Este cliente ya tiene un expediente en curso (" + String.join(", ", existingFolios) + "). Explica por qué se abre otro (mínimo "
                + MIN_DUPLICATE_REASON_LENGTH + " caracteres), p. ej. \"Segunda propiedad: departamento en Providencia\".");
      }
    }

    ResolvedPropertyType propertyType = resolvePropertyType(command.propertySubtypeId(), command.propertyTypeDetail(), null);
    String folio = generateFolio();
    Expediente expediente =
        new Expediente(
            folio,
            displayNameOf(command.personType(), command.participants()),
            command.personType(),
            signerCharacterOf(command.personType(), command.signedByAttorney(), command.participants()),
            command.accreditationType(),
            command.condominiumRegime(),
            propertyType.caseType(),
            command.operationType() != null ? command.operationType() : OperationType.SALE,
            command.declaredLegalStatus() != null ? command.declaredLegalStatus() : PropertyLegalStatus.EN_REVISION,
            blankToNull(command.propertyAddress()),
            blankToNull(command.propertyReference()),
            command.actor().userId(),
            command.assignedAdvisorId(),
            command.assignedAdvisorName());
    expediente.classifyProperty(propertyType.classification());
    if (command.legalDetails() != null) {
      expediente.replaceLegalDetailsJson(writeLegalDetails(command.legalDetails()));
    }
    // Control de Cambios #27: clave estructurada con el siguiente consecutivo de su combinación.
    propertyKeys.assignAutomatically(expediente);
    expedienteRepository.save(expediente);

    int ordinal = 1;
    for (ParticipantInput input : command.participants()) {
      ExpedienteParticipant participant = new ExpedienteParticipant(expediente.getId(), input.role(), input.fullName().strip(), ordinal++);
      participant.update(input.role(), input.fullName().strip(), detailsOrEmpty(input.details()));
      participantRepository.save(participant);
    }

    manualClientDataRepository.save(new ManualClientData(expediente.getId()));

    events.publishEvent(new ExpedienteCreated(expediente.getId(), folio, command.actor().userId(), command.actor()));
    if (!duplicates.isEmpty()) {
      events.publishEvent(new DuplicateClientAuthorized(expediente.getId(), existingFolios, duplicateReason, command.actor()));
    }
    publishRequirements(expediente);
    return expediente;
  }

  @Transactional(readOnly = true)
  public Expediente get(UUID id) {
    return expedienteRepository.findById(id).orElseThrow(() -> new NotFoundException("Expediente", id));
  }

  @Transactional(readOnly = true)
  public Page<Expediente> listAll(Pageable pageable) {
    return expedienteRepository.findAll(pageable);
  }

  /** Control de Cambios #24: el asesor ve los expedientes que tiene asignados. */
  @Transactional(readOnly = true)
  public Page<Expediente> listOwn(UUID userId, Pageable pageable) {
    return expedienteRepository.findByAssignedAdvisorId(userId, pageable);
  }

  /**
   * Control de Cambios #24: filtros de cartera (tipo de propiedad, operación y asesor asignado).
   * unassigned = solo los expedientes sin asesor.
   */
  public record PortfolioFilter(
      // Control de Cambios #26: categoría y/o subcategoría del catálogo; unclassified = solo los pendientes de clasificación.
      UUID categoryId, UUID subtypeId, boolean unclassified, OperationType operationType, UUID advisorId, boolean unassigned) {

    public static final PortfolioFilter NONE = new PortfolioFilter(null, null, false, null, null, false);
  }

  /**
   * Listado con búsqueda (campos y reglas en {@link ExpedienteTextSearch}), filtro por estatus y
   * filtros de cartera. ownerUserId null = todos los expedientes; si no, solo
   * los asignados a ese asesor. archived = solo los archivados; si no, solo los activos.
   */
  @Transactional(readOnly = true)
  public Page<Expediente> search(
      UUID ownerUserId, String query, Set<ExpedienteStatus> statuses, PortfolioFilter filter, boolean archived, Pageable pageable) {
    return search(ownerUserId, query, statuses, filter, archived, false, pageable);
  }

  /** closedOnly (CC#32): solo los que tienen el seguimiento de cierre completado. */
  @Transactional(readOnly = true)
  public Page<Expediente> search(
      UUID ownerUserId, String query, Set<ExpedienteStatus> statuses, PortfolioFilter filter, boolean archived, boolean closedOnly, Pageable pageable) {
    Specification<Expediente> spec = visibleWith(ownerUserId, filter);
    spec = spec.and((root, q, cb) -> archived ? cb.isNotNull(root.get("archivedAt")) : cb.isNull(root.get("archivedAt")));
    if (closedOnly) {
      spec = spec.and((root, q, cb) -> cb.isNotNull(root.get("closingCompletedOn")));
    }
    if (statuses != null && !statuses.isEmpty()) {
      spec = spec.and((root, q, cb) -> root.get("status").in(statuses));
    }
    List<String> words = ExpedienteTextSearch.words(query);
    if (!words.isEmpty()) {
      spec = spec.and(ExpedienteTextSearch.matching(words));
    }
    return expedienteRepository.findAll(spec, pageable);
  }

  /** active/archived: cuántos expedientes que el usuario puede ver coinciden con la búsqueda sin contar ningún filtro. */
  public record SearchReach(long active, long archived) {}

  /**
   * Control de Cambios #59: para avisar que la búsqueda sí tiene coincidencias pero un filtro las
   * esconde. Solo cuenta lo que el usuario puede ver. null = no se está buscando nada.
   */
  @Transactional(readOnly = true)
  public SearchReach searchReach(UUID ownerUserId, String query) {
    List<String> words = ExpedienteTextSearch.words(query);
    if (words.isEmpty()) {
      return null;
    }
    Specification<Expediente> spec = visibleWith(ownerUserId, PortfolioFilter.NONE).and(ExpedienteTextSearch.matching(words));
    return new SearchReach(
        expedienteRepository.count(spec.and((root, q, cb) -> cb.isNull(root.get("archivedAt")))),
        expedienteRepository.count(spec.and((root, q, cb) -> cb.isNotNull(root.get("archivedAt")))));
  }

  /** Control de Cambios #59: en qué campos coincidió cada expediente de la página (vacío si no se está buscando). */
  @Transactional(readOnly = true)
  public Map<UUID, List<String>> matchedFields(List<Expediente> page, String query) {
    List<String> words = ExpedienteTextSearch.words(query);
    if (words.isEmpty() || page.isEmpty()) {
      return Map.of();
    }
    List<UUID> ids = page.stream().map(Expediente::getId).toList();
    Map<UUID, List<ExpedienteParticipant>> participants =
        participantRepository.findByExpedienteIdIn(ids).stream()
            .collect(java.util.stream.Collectors.groupingBy(ExpedienteParticipant::getExpedienteId));
    Map<UUID, ManualClientData> clients =
        manualClientDataRepository.findAllById(ids).stream()
            .collect(java.util.stream.Collectors.toMap(ManualClientData::getExpedienteId, java.util.function.Function.identity()));
    return page.stream()
        .collect(
            java.util.stream.Collectors.toMap(
                Expediente::getId,
                e -> ExpedienteTextSearch.matchedFields(words, e, participants.getOrDefault(e.getId(), List.of()), clients.get(e.getId()))));
  }

  /** Archivados que puede ver el usuario (ownerUserId null = todos). */
  @Transactional(readOnly = true)
  public long countArchived(UUID ownerUserId) {
    return ownerUserId == null ? expedienteRepository.countByArchivedAtIsNotNull() : expedienteRepository.countByAssignedAdvisorIdAndArchivedAtIsNotNull(ownerUserId);
  }

  /** CC#32: activos con el cierre completado que puede ver el usuario (ownerUserId null = todos). */
  @Transactional(readOnly = true)
  public long countClosed(UUID ownerUserId) {
    return ownerUserId == null
        ? expedienteRepository.countByClosingCompletedOnIsNotNullAndArchivedAtIsNull()
        : expedienteRepository.countByAssignedAdvisorIdAndClosingCompletedOnIsNotNullAndArchivedAtIsNull(ownerUserId);
  }

  /** Total de expedientes activos por estatus (los que puede ver el usuario, con los filtros de cartera). */
  @Transactional(readOnly = true)
  public Map<ExpedienteStatus, Long> countByStatus(UUID ownerUserId, PortfolioFilter filter) {
    Map<ExpedienteStatus, Long> counts = new EnumMap<>(ExpedienteStatus.class);
    for (Object[] row : portfolioRows(ownerUserId)) {
      if (matches(row, filter)) {
        counts.merge((ExpedienteStatus) row[4], ((Number) row[5]).longValue(), Long::sum);
      }
    }
    return counts;
  }

  /**
   * Control de Cambios #24: cartera agregada para los reportes (filas: tratamiento del inmueble,
   * operación, asesor asignado, nombre del asesor, estatus, total, categoría, subcategoría).
   */
  @Transactional(readOnly = true)
  public List<Object[]> portfolioRows(UUID ownerUserId) {
    return ownerUserId == null ? expedienteRepository.portfolioRows() : expedienteRepository.portfolioRowsOf(ownerUserId);
  }

  /** ¿Una fila de {@link #portfolioRows} cumple el filtro? */
  public static boolean matches(Object[] row, PortfolioFilter filter) {
    if (filter == null) {
      return true;
    }
    if (filter.categoryId() != null && !filter.categoryId().equals(row[6])) {
      return false;
    }
    if (filter.subtypeId() != null && !filter.subtypeId().equals(row[7])) {
      return false;
    }
    if (filter.unclassified() && row[7] != null) {
      return false;
    }
    if (filter.operationType() != null && filter.operationType() != row[1]) {
      return false;
    }
    if (filter.unassigned()) {
      return row[2] == null;
    }
    return filter.advisorId() == null || filter.advisorId().equals(row[2]);
  }

  private static Specification<Expediente> visibleWith(UUID ownerUserId, PortfolioFilter filter) {
    Specification<Expediente> spec = (root, q, cb) -> cb.conjunction();
    if (ownerUserId != null) {
      spec = spec.and((root, q, cb) -> cb.equal(root.get("assignedAdvisorId"), ownerUserId));
    }
    if (filter == null) {
      return spec;
    }
    if (filter.categoryId() != null) {
      spec = spec.and((root, q, cb) -> cb.equal(root.get("propertyCategoryId"), filter.categoryId()));
    }
    if (filter.subtypeId() != null) {
      spec = spec.and((root, q, cb) -> cb.equal(root.get("propertySubtypeId"), filter.subtypeId()));
    }
    if (filter.unclassified()) {
      spec = spec.and((root, q, cb) -> cb.isNull(root.get("propertySubtypeId")));
    }
    if (filter.operationType() != null) {
      spec = spec.and((root, q, cb) -> cb.equal(root.get("operationType"), filter.operationType()));
    }
    if (filter.unassigned()) {
      spec = spec.and((root, q, cb) -> cb.isNull(root.get("assignedAdvisorId")));
    } else if (filter.advisorId() != null) {
      spec = spec.and((root, q, cb) -> cb.equal(root.get("assignedAdvisorId"), filter.advisorId()));
    }
    return spec;
  }

  @Transactional(readOnly = true)
  public List<ExpedienteParticipant> participantsOf(UUID expedienteId) {
    return participantRepository.findByExpedienteIdOrderByOrdinalAsc(expedienteId);
  }

  @Transactional(readOnly = true)
  public ManualClientData manualDataOf(UUID expedienteId) {
    return manualClientDataRepository
        .findById(expedienteId)
        .orElseThrow(() -> new NotFoundException("Datos manuales del expediente", expedienteId));
  }

  @Transactional(readOnly = true)
  public LegalDetails legalDetailsOf(UUID expedienteId) {
    return readLegalDetails(get(expedienteId).getLegalDetailsJson());
  }

  @Transactional(readOnly = true)
  public List<ExpedienteChange> changesOf(UUID expedienteId) {
    return changeRepository.findByExpedienteIdOrderByChangedAtDesc(expedienteId);
  }

  @Transactional(readOnly = true)
  public List<RequiredDocumentSpec> requirementsOf(UUID expedienteId) {
    return computeRequirements(get(expedienteId));
  }

  // ---------------------------------------------------------------------
  // Correcciones controladas (con historial y nueva versión de contrato)
  // ---------------------------------------------------------------------

  public record ConfigurationCorrection(
      PersonType personType,
      boolean signedByAttorney,
      AccreditationType accreditationType,
      boolean condominiumRegime,
      // Control de Cambios #26: null = conserva el tipo actual (solo si sigue pendiente de clasificación).
      UUID propertySubtypeId,
      String propertyTypeDetail,
      // null = conserva la operación actual.
      OperationType operationType,
      PropertyLegalStatus declaredLegalStatus,
      String propertyAddress,
      // CC#39: null = conserva la referencia actual.
      String propertyReference) {

    public ConfigurationCorrection(
        PersonType personType,
        boolean signedByAttorney,
        AccreditationType accreditationType,
        boolean condominiumRegime,
        UUID propertySubtypeId,
        String propertyTypeDetail,
        OperationType operationType,
        PropertyLegalStatus declaredLegalStatus,
        String propertyAddress) {
      this(
          personType, signedByAttorney, accreditationType, condominiumRegime, propertySubtypeId, propertyTypeDetail, operationType,
          declaredLegalStatus, propertyAddress, null);
    }
  }

  public Expediente correctConfiguration(UUID expedienteId, ConfigurationCorrection correction, Actor actor, String reason) {
    Expediente expediente = get(expedienteId);
    expediente.ensureCorrectable();
    List<ExpedienteParticipant> participants = participantsOf(expedienteId);
    List<ParticipantInput> inputs = participants.stream().map(ExpedienteService::toInput).toList();
    validateParticipants(correction.personType(), correction.signedByAttorney(), inputs);

    ResolvedPropertyType propertyType = resolvePropertyType(correction.propertySubtypeId(), correction.propertyTypeDetail(), expediente);
    Map<String, String> before = configurationSnapshot(expediente);
    expediente.classifyProperty(propertyType.classification());
    expediente.reconfigure(
        new Expediente.Configuration(
            displayNameOf(correction.personType(), inputs),
            correction.personType(),
            signerCharacterOf(correction.personType(), correction.signedByAttorney(), inputs),
            correction.accreditationType(),
            correction.condominiumRegime(),
            propertyType.caseType(),
            correction.operationType() != null ? correction.operationType() : expediente.getOperationType(),
            correction.declaredLegalStatus(),
            blankToNull(correction.propertyAddress())));
    recordChanges(expediente, "Datos del expediente", before, configurationSnapshot(expediente), actor, reason);
    // CC#39: la referencia solo ayuda al cliente a reconocer su liga; no forma parte del contrato.
    if (correction.propertyReference() != null) {
      String previous = expediente.getPropertyReference();
      expediente.correctPropertyReference(blankToNull(correction.propertyReference()));
      recordChanges(
          expediente,
          "Datos del expediente",
          Map.of("Referencia del inmueble que ve el cliente", Objects.toString(previous, "")),
          Map.of("Referencia del inmueble que ve el cliente", Objects.toString(expediente.getPropertyReference(), "")),
          actor,
          reason,
          false);
    }
    publishRequirements(expediente);
    return expediente;
  }

  /**
   * Control de Cambios #26: clasificar un expediente pendiente (o cambiar su subcategoría) sin pasar
   * por la corrección completa. Se permite en cualquier etapa siempre que no cambie el tratamiento de
   * documentos y contrato; si cambia, debe hacerse con la corrección de datos (nueva versión del contrato).
   */
  public Expediente classifyProperty(UUID expedienteId, UUID subtypeId, String detail, Actor actor, String reason) {
    Expediente expediente = get(expedienteId);
    ResolvedPropertyType propertyType = resolvePropertyType(subtypeId, detail, expediente);
    if (propertyType.caseType() != expediente.getPropertyCaseType()) {
      throw new ConflictException(
          "PROPERTY_TYPE_CHANGES_CONTRACT",
          "Ese tipo de inmueble cambia los documentos que se piden o el modelo de contrato. Hazlo desde \"Corregir datos del expediente\".");
    }
    String previous = expediente.propertyTypeLabel();
    expediente.classifyProperty(propertyType.classification());
    String current = expediente.propertyTypeLabel();
    if (!Objects.equals(previous, current)) {
      changeRepository.save(
          new ExpedienteChange(expediente.getId(), clock.instant(), actor, "Datos del expediente", "Tipo de inmueble", previous, current, emptyToNull(reason)));
      events.publishEvent(new ExpedienteDataCorrected(expediente.getId(), actor, "Datos del expediente", List.of("Tipo de inmueble"), emptyToNull(reason), false));
      // La subcategoría decide si es terreno (recibos de luz y agua opcionales).
      publishRequirements(expediente);
    }
    return expediente;
  }

  /** Tratamiento de documentos/contrato y clasificación que corresponden a la subcategoría elegida. */
  private record ResolvedPropertyType(PropertyCaseType caseType, Expediente.PropertyClassification classification) {}

  /**
   * subtypeId null solo se acepta para conservar un expediente que ya estaba pendiente de
   * clasificación (current != null y sin subcategoría). Una subcategoría desactivada solo se acepta
   * si es la que el expediente ya tenía.
   */
  private ResolvedPropertyType resolvePropertyType(UUID subtypeId, String detail, Expediente current) {
    if (subtypeId == null) {
      if (current != null && current.getPropertySubtypeId() == null) {
        return new ResolvedPropertyType(current.getPropertyCaseType(), current.propertyClassification());
      }
      throw new UnprocessableException("PROPERTY_TYPE_REQUIRED", "Selecciona el tipo de inmueble (la subcategoría, no solo la categoría).");
    }
    PropertyCatalog.Subtype subtype =
        propertyCatalog.subtype(subtypeId).orElseThrow(() -> new UnprocessableException("PROPERTY_TYPE_REQUIRED", "Ese tipo de inmueble no existe en el catálogo."));
    boolean keepsCurrent = current != null && subtypeId.equals(current.getPropertySubtypeId());
    if (!subtype.active() && !keepsCurrent) {
      throw new UnprocessableException("PROPERTY_TYPE_INACTIVE", "\"" + subtype.name() + "\" ya no se ofrece en el catálogo. Elige otro tipo de inmueble.");
    }
    String cleanDetail = subtype.requiresDetail() ? blankToNull(detail) : null;
    if (subtype.requiresDetail() && cleanDetail == null) {
      throw new UnprocessableException("PROPERTY_TYPE_DETAIL_REQUIRED", "Describe el tipo de inmueble (elegiste \"" + subtype.name() + "\").");
    }
    if (cleanDetail != null && cleanDetail.length() > 160) {
      throw new UnprocessableException("PROPERTY_TYPE_DETAIL_REQUIRED", "La descripción del tipo de inmueble no puede pasar de 160 caracteres.");
    }
    // Al conservar la subcategoría de antes se conserva también su nombre tal como estaba.
    String subtypeName = keepsCurrent ? current.getPropertySubtypeName() : subtype.name();
    String categoryName = keepsCurrent ? current.getPropertyCategoryName() : subtype.categoryName();
    // (y su tratamiento: si el administrador cambió después el del catálogo, no se aplica en silencio).
    return new ResolvedPropertyType(
        keepsCurrent ? current.getPropertyCaseType() : PropertyCaseType.valueOf(subtype.caseType()),
        new Expediente.PropertyClassification(subtype.categoryId(), categoryName, subtype.id(), subtypeName, cleanDetail));
  }

  /**
   * Control de Cambios #24: el administrador o directivo cambia el asesor asignado. Queda en el
   * historial del expediente (anterior, nuevo, quién y cuándo); no genera nueva versión del
   * contrato porque el asesor no forma parte de él.
   */
  public Expediente reassignAdvisor(UUID expedienteId, UUID advisorId, String advisorName, Actor actor, String reason) {
    Expediente expediente = get(expedienteId);
    if (advisorId.equals(expediente.getAssignedAdvisorId())) {
      return expediente;
    }
    String previous = expediente.getAssignedAdvisorName();
    expediente.assignAdvisor(advisorId, advisorName);
    changeRepository.save(
        new ExpedienteChange(
            expediente.getId(), clock.instant(), actor, "Asesor asignado", "Asesor asignado", emptyToNull(previous), advisorName, emptyToNull(reason)));
    events.publishEvent(new ExpedienteDataCorrected(expediente.getId(), actor, "Asesor asignado", List.of("Asesor asignado"), emptyToNull(reason), false));
    return expediente;
  }

  /** Saca el expediente del listado de trabajo sin tocar su estatus ni sus documentos; queda en el historial. */
  public Expediente archive(UUID expedienteId, Actor actor, String reason) {
    Expediente expediente = get(expedienteId);
    String why = blankToNull(reason);
    expediente.archive(actor.userId(), why, clock.instant());
    changeRepository.save(new ExpedienteChange(expediente.getId(), clock.instant(), actor, "Archivo", "Archivado", "No", "Sí", why));
    events.publishEvent(new ExpedienteArchived(expediente.getId(), why, actor));
    return expediente;
  }

  public Expediente unarchive(UUID expedienteId, Actor actor) {
    Expediente expediente = get(expedienteId);
    expediente.unarchive();
    changeRepository.save(new ExpedienteChange(expediente.getId(), clock.instant(), actor, "Archivo", "Archivado", "Sí", "No", null));
    events.publishEvent(new ExpedienteUnarchived(expediente.getId(), actor));
    return expediente;
  }

  /**
   * El domicilio y la situación jurídica no se piden al crear el expediente:
   * se toman de lo leído en los documentos del inmueble. Solo se llena lo que
   * sigue vacío / "en revisión"; nunca se pisa un dato capturado por alguien.
   */
  @Override
  public void completePropertyDataFromDocuments(UUID expedienteId, String propertyAddress, PropertyLegalStatus legalStatus) {
    Expediente expediente = get(expedienteId);
    if (!expediente.isCorrectable()) {
      return;
    }
    Expediente.Configuration current = expediente.configuration();
    boolean fillAddress = blankToNull(current.propertyAddress()) == null && blankToNull(propertyAddress) != null;
    boolean fillStatus = current.declaredLegalStatus() == PropertyLegalStatus.EN_REVISION && legalStatus != null && legalStatus != PropertyLegalStatus.EN_REVISION;
    if (!fillAddress && !fillStatus) {
      return;
    }
    Map<String, String> before = configurationSnapshot(expediente);
    expediente.reconfigure(
        new Expediente.Configuration(
            current.ownerDisplayName(),
            current.personType(),
            current.signerCharacter(),
            current.accreditationType(),
            current.condominiumRegime(),
            current.propertyCaseType(),
            current.operationType(),
            fillStatus ? legalStatus : current.declaredLegalStatus(),
            fillAddress ? propertyAddress.strip() : current.propertyAddress()));
    recordChanges(expediente, "Datos del expediente", before, configurationSnapshot(expediente), Actor.system(), "Tomado de los documentos del inmueble");
  }

  private static final String AUTOFILL_REASON = "Leído por la IA en los documentos del expediente";

  @Override
  public int completeFromDocuments(UUID expedienteId, DocumentFill fill) {
    Expediente expediente = get(expedienteId);
    // Con el contrato ya enviado a firma no se cambia nada por cuenta propia: invalidaría ese contrato.
    if (!expediente.isCorrectable() || fill == null || expediente.getStatus().ordinal() >= ExpedienteStatus.READY_FOR_SIGNATURE.ordinal()) {
      return 0;
    }
    String reason = fill.source() == null || fill.source().isBlank() ? AUTOFILL_REASON : AUTOFILL_REASON + " (" + fill.source() + ")";
    int filled = 0;

    // Datos legales: se completa campo por campo sobre el JSON guardado; un valor que no se
    // puede leer como el tipo del campo (p. ej. una fecha mal formada) se omite.
    if (fill.legal() != null && !fill.legal().isEmpty()) {
      LegalDetails current = readLegalDetails(expediente.getLegalDetailsJson());
      com.fasterxml.jackson.databind.node.ObjectNode tree = objectMapper.valueToTree(current == null ? LegalDetails.empty() : current);
      LegalDetails result = current;
      for (Map.Entry<String, String> entry : fill.legal().entrySet()) {
        String[] path = entry.getKey().split("\\.", 2);
        String value = blankToNull(entry.getValue());
        if (path.length != 2 || value == null) {
          continue;
        }
        JsonNode section = tree.get(path[0]);
        if (section != null && !section.isNull() && section.hasNonNull(path[1]) && !section.get(path[1]).asText().isBlank()) {
          continue;
        }
        com.fasterxml.jackson.databind.node.ObjectNode candidate = tree.deepCopy();
        com.fasterxml.jackson.databind.node.ObjectNode target =
            section == null || section.isNull() ? candidate.putObject(path[0]) : (com.fasterxml.jackson.databind.node.ObjectNode) candidate.get(path[0]);
        target.put(path[1], value);
        try {
          result = objectMapper.treeToValue(candidate, LegalDetails.class);
          tree = candidate;
          filled++;
        } catch (Exception e) {
          // Dato con otro formato: se deja para que lo capture una persona.
        }
      }
      if (result != current) {
        Map<String, String> before = flatten(current);
        expediente.replaceLegalDetailsJson(writeLegalDetails(result));
        recordChanges(expediente, "Datos legales", before, flatten(result), Actor.system(), reason);
      }
    }

    // Superficies del Anexo A.
    if (fill.landAreaM2() != null || fill.builtAreaM2() != null) {
      ManualClientData data = manualDataOf(expedienteId);
      BigDecimal land = data.getLandAreaM2() == null ? fill.landAreaM2() : null;
      BigDecimal built = data.getBuiltAreaM2() == null ? fill.builtAreaM2() : null;
      if (land != null || built != null) {
        Map<String, String> before = data.snapshot();
        data.update(
            new ManualClientData.ManualClientDataUpdate(
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, land, built, null, false));
        recordChanges(expediente, "Datos del cliente e inmueble", before, data.snapshot(), Actor.system(), reason);
        filled += (land != null ? 1 : 0) + (built != null ? 1 : 0);
      }
    }

    // Datos de cada participante.
    if (fill.participants() != null) {
      for (ExpedienteParticipant participant : participantsOf(expedienteId)) {
        Map<String, String> values = fill.participants().get(participant.getId());
        if (values == null || values.isEmpty()) {
          continue;
        }
        ExpedienteParticipant.Details d = participant.details();
        int before = filled;
        String nationality = d.nationality();
        IdDocumentType idType = d.idDocumentType();
        String idNumber = d.idDocumentNumber();
        String idIssuer = d.idDocumentIssuer();
        LocalDate birthDate = d.birthDate();
        String rfc = d.rfc();
        String curp = d.curp();
        String address = d.address();
        if (blankToNull(nationality) == null && blankToNull(values.get("nationality")) != null) {
          nationality = values.get("nationality").strip();
          filled++;
        }
        if (idType == null && values.get("idDocumentType") != null) {
          try {
            idType = IdDocumentType.valueOf(values.get("idDocumentType").strip());
            filled++;
          } catch (IllegalArgumentException ignored) {
            // Otro tipo de identificación: lo elige una persona.
          }
        }
        if (blankToNull(idNumber) == null && blankToNull(values.get("idDocumentNumber")) != null) {
          idNumber = values.get("idDocumentNumber").strip();
          filled++;
        }
        if (blankToNull(idIssuer) == null && blankToNull(values.get("idDocumentIssuer")) != null) {
          idIssuer = values.get("idDocumentIssuer").strip();
          filled++;
        }
        if (birthDate == null && values.get("birthDate") != null) {
          try {
            birthDate = LocalDate.parse(values.get("birthDate").strip());
            filled++;
          } catch (java.time.format.DateTimeParseException ignored) {
            // Fecha ilegible: la captura una persona.
          }
        }
        if (blankToNull(rfc) == null && blankToNull(values.get("rfc")) != null) {
          rfc = values.get("rfc").strip();
          filled++;
        }
        if (blankToNull(curp) == null && blankToNull(values.get("curp")) != null) {
          curp = values.get("curp").strip();
          filled++;
        }
        if (blankToNull(address) == null && blankToNull(values.get("address")) != null) {
          address = values.get("address").strip();
          filled++;
        }
        if (filled > before) {
          Map<String, String> snapshot = participantSnapshot(participant);
          participant.update(
              participant.getRole(),
              participant.getFullName(),
              new ExpedienteParticipant.Details(
                  nationality, idType, idNumber, idIssuer, birthDate, d.civilStatus(), d.maritalRegime(), rfc, curp, d.email(), d.phone(), address));
          recordChanges(expediente, "Participante: " + participant.getFullName(), snapshot, participantSnapshot(participant), Actor.system(), reason);
        }
      }
    }
    return filled;
  }

  public LegalDetails updateLegalDetails(UUID expedienteId, LegalDetails details, Actor actor, String reason) {
    Expediente expediente = get(expedienteId);
    expediente.ensureCorrectable();
    Map<String, String> before = flatten(readLegalDetails(expediente.getLegalDetailsJson()));
    expediente.replaceLegalDetailsJson(writeLegalDetails(details));
    recordChanges(expediente, "Datos legales", before, flatten(details), actor, reason);
    return details;
  }

  public ExpedienteParticipant addParticipant(UUID expedienteId, ParticipantInput input, Actor actor, String reason) {
    Expediente expediente = get(expedienteId);
    expediente.ensureCorrectable();
    List<ExpedienteParticipant> current = participantsOf(expedienteId);
    List<ParticipantInput> inputs = new ArrayList<>(current.stream().map(ExpedienteService::toInput).toList());
    inputs.add(input);
    validateParticipants(expediente.getPersonType(), expediente.getSignerCharacter() == SignerCharacter.APODERADO, inputs);

    int ordinal = current.stream().mapToInt(ExpedienteParticipant::getOrdinal).max().orElse(0) + 1;
    ExpedienteParticipant participant = new ExpedienteParticipant(expedienteId, input.role(), input.fullName().strip(), ordinal);
    participant.update(input.role(), input.fullName().strip(), detailsOrEmpty(input.details()));
    participantRepository.save(participant);

    recordChanges(
        expediente,
        "Participantes",
        Map.of(),
        Map.of("Participante agregado", roleLabel(input.role()) + ": " + input.fullName().strip()),
        actor,
        reason);
    refreshDerivedFields(expediente);
    publishRequirements(expediente);
    return participant;
  }

  public ExpedienteParticipant updateParticipant(UUID expedienteId, UUID participantId, ParticipantInput input, Actor actor, String reason) {
    Expediente expediente = get(expedienteId);
    expediente.ensureCorrectable();
    ExpedienteParticipant participant = participantOf(expedienteId, participantId);

    List<ParticipantInput> inputs =
        participantsOf(expedienteId).stream().map(p -> p.getId().equals(participantId) ? input : toInput(p)).toList();
    validateParticipants(expediente.getPersonType(), expediente.getSignerCharacter() == SignerCharacter.APODERADO, inputs);

    Map<String, String> before = participantSnapshot(participant);
    participant.update(input.role(), input.fullName().strip(), detailsOrEmpty(input.details()));
    recordChanges(expediente, "Participante: " + participant.getFullName(), before, participantSnapshot(participant), actor, reason);
    refreshDerivedFields(expediente);
    publishRequirements(expediente);
    return participant;
  }

  public void removeParticipant(UUID expedienteId, UUID participantId, Actor actor, String reason) {
    Expediente expediente = get(expedienteId);
    expediente.ensureCorrectable();
    ExpedienteParticipant participant = participantOf(expedienteId, participantId);
    List<ParticipantInput> remaining =
        participantsOf(expedienteId).stream().filter(p -> !p.getId().equals(participantId)).map(ExpedienteService::toInput).toList();
    validateParticipants(expediente.getPersonType(), expediente.getSignerCharacter() == SignerCharacter.APODERADO, remaining);

    participantRepository.delete(participant);
    participantRepository.flush();
    int ordinal = 1;
    for (ExpedienteParticipant p : participantsOf(expedienteId)) {
      p.moveTo(ordinal++);
    }
    recordChanges(
        expediente,
        "Participantes",
        Map.of("Participante eliminado", roleLabel(participant.getRole()) + ": " + participant.getFullName()),
        Map.of(),
        actor,
        reason);
    refreshDerivedFields(expediente);
    publishRequirements(expediente);
  }

  /**
   * Datos manuales (precio, datos de contacto, Anexo A...). Si el cambio lo
   * hace el staff y ya hay un contrato generado, también invalida ese
   * contrato (ver contracts). Fusiona, no reemplaza: un campo ausente no
   * borra el valor guardado.
   */
  public ManualClientData updateManualData(UUID expedienteId, ManualClientDataUpdate update, Actor actor, String reason) {
    Expediente expediente = get(expedienteId);
    ManualClientData data = manualDataOf(expedienteId);
    Map<String, String> before = data.snapshot();
    data.update(update);
    Map<String, String> after = data.snapshot();
    // CC#34: el precio sugerido por el cliente es informativo; no cuenta como corrección del contrato.
    Map<String, String> contractBefore = withoutSuggestedPrice(before);
    Map<String, String> contractAfter = withoutSuggestedPrice(after);
    if (!contractBefore.equals(contractAfter)) {
      // Si no se permite corregir, la excepción revierte la transacción completa.
      expediente.ensureCorrectable();
    }
    recordChanges(expediente, "Datos del cliente e inmueble", contractBefore, contractAfter, actor, reason);
    recordChanges(
        expediente,
        "Datos del cliente e inmueble",
        Map.of(ManualClientData.SUGGESTED_PRICE_FIELD, Objects.toString(before.get(ManualClientData.SUGGESTED_PRICE_FIELD), "")),
        Map.of(ManualClientData.SUGGESTED_PRICE_FIELD, Objects.toString(after.get(ManualClientData.SUGGESTED_PRICE_FIELD), "")),
        actor,
        reason,
        false);

    // El estado civil del propietario principal alimenta la política (acta de matrimonio).
    if (update.civilStatus() != null) {
      participantsOf(expedienteId).stream()
          .filter(p -> p.getOrdinal() == 1 && p.isOwner() && expediente.getPersonType() == PersonType.FISICA)
          .findFirst()
          .ifPresent(p -> p.declareCivilStatus(update.civilStatus(), p.details().maritalRegime()));
    }
    publishRequirements(expediente);
    return data;
  }

  /** El cliente, desde su liga, declara el estado civil de un titular persona física. */
  public ExpedienteParticipant declareCivilStatus(UUID expedienteId, UUID participantId, CivilStatus civilStatus, MaritalRegime regime) {
    Expediente expediente = get(expedienteId);
    if (expediente.getPersonType() != PersonType.FISICA) {
      throw new UnprocessableException("NOT_APPLICABLE", "El estado civil no aplica a una persona moral.");
    }
    ExpedienteParticipant participant = participantOf(expedienteId, participantId);
    if (!participant.isOwner()) {
      throw new UnprocessableException("NOT_APPLICABLE", "El estado civil solo se captura para propietarios.");
    }
    Map<String, String> before = participantSnapshot(participant);
    if (civilStatus != participant.getCivilStatus() || regime != participant.details().maritalRegime()) {
      expediente.ensureCorrectable();
    }
    participant.declareCivilStatus(civilStatus, regime);
    recordChanges(expediente, "Participante: " + participant.getFullName(), before, participantSnapshot(participant), Actor.client(), null);
    publishRequirements(expediente);
    return participant;
  }

  /**
   * CC#51: correo y teléfono de cada persona capturados por el cliente en su liga; quedan en los
   * datos de esa persona para el contrato. No toca el aviso de privacidad.
   */
  public ExpedienteParticipant declareContactByClient(UUID expedienteId, UUID participantId, String email, String phone) {
    Expediente expediente = get(expedienteId);
    ExpedienteParticipant participant = participantOf(expedienteId, participantId);
    Map<String, String> before = participantSnapshot(participant);
    participant.declareContact(email, phone);
    Map<String, String> after = participantSnapshot(participant);
    if (!before.equals(after)) {
      expediente.ensureCorrectable();
      recordChanges(expediente, "Participante: " + participant.getFullName(), before, after, Actor.client(), null);
    }
    return participant;
  }

  // ---------------------------------------------------------------------
  // Titulares capturados por el cliente desde su liga
  // ---------------------------------------------------------------------

  private static final String CLIENT_CORRECTION_REASON = "Corrección del cliente desde su liga";

  /**
   * El cliente solo corrige titulares mientras se reciben o revisan sus
   * documentos; una vez aprobados (contrato en preparación) lo hace el asesor.
   */
  private Expediente clientEditable(UUID expedienteId) {
    Expediente expediente = get(expedienteId);
    if (expediente.getPersonType() != PersonType.FISICA) {
      throw new UnprocessableException(
          "NOT_APPLICABLE", "En persona moral los titulares los corrige tu asesor.");
    }
    switch (expediente.getStatus()) {
      case WAITING_DOCUMENTS, DOCUMENTS_RECEIVED, UNDER_REVIEW, CORRECTIONS_REQUESTED -> {
        return expediente;
      }
      default ->
          throw new com.c21genera.shared.domain.ConflictException(
              "CLIENT_EDIT_CLOSED", "Tus documentos ya fueron aprobados; pide a tu asesor que corrija los titulares.");
    }
  }

  /** El cliente agrega un copropietario; documents pide sus documentos (ver publishRequirements). */
  public ExpedienteParticipant addCoOwnerByClient(UUID expedienteId, String fullName) {
    clientEditable(expedienteId);
    return addParticipant(
        expedienteId,
        new ParticipantInput(ParticipantRole.CO_OWNER, fullName, null),
        Actor.client(),
        CLIENT_CORRECTION_REASON);
  }

  /** El cliente corrige el nombre de un titular (propietario o copropietario); conserva rol y demás datos. */
  public ExpedienteParticipant renameOwnerByClient(UUID expedienteId, UUID participantId, String fullName) {
    clientEditable(expedienteId);
    ExpedienteParticipant participant = participantOf(expedienteId, participantId);
    if (!participant.isOwner()) {
      throw new UnprocessableException("NOT_APPLICABLE", "Solo puedes corregir el nombre de los propietarios.");
    }
    return updateParticipant(
        expedienteId,
        participantId,
        new ParticipantInput(participant.getRole(), fullName, participant.details()),
        Actor.client(),
        CLIENT_CORRECTION_REASON);
  }

  /** El cliente quita un copropietario registrado de más; el propietario principal no se puede quitar. */
  public void removeCoOwnerByClient(UUID expedienteId, UUID participantId) {
    clientEditable(expedienteId);
    if (participantOf(expedienteId, participantId).getRole() != ParticipantRole.CO_OWNER) {
      throw new UnprocessableException("NOT_APPLICABLE", "Solo puedes quitar copropietarios.");
    }
    removeParticipant(expedienteId, participantId, Actor.client(), CLIENT_CORRECTION_REASON);
  }

  // ---------------------------------------------------------------------
  // API pública del módulo
  // ---------------------------------------------------------------------

  @Override
  @Transactional(readOnly = true)
  public ExpedienteLifecycleApi.ManualClientDataView getManualData(UUID expedienteId) {
    ManualClientData d = manualDataOf(expedienteId);
    return new ExpedienteLifecycleApi.ManualClientDataView(
        d.getAuthorizedPrice(),
        d.getContractSignatureDate(),
        d.getEmail(),
        d.getPhone(),
        d.getNotificationAddress(),
        d.getVisitInstructions(),
        d.getMarketingDataAuthorized(),
        d.getReceiveAdsAuthorized(),
        d.getAdditionalServicesRequested(),
        d.getBedrooms(),
        d.getBathrooms(),
        d.getParkingSpots(),
        d.getConservationStatus(),
        d.getAvailableServices(),
        d.getRelevantFeatures(),
        d.getLandAreaM2(),
        d.getBuiltAreaM2());
  }

  @Override
  @Transactional(readOnly = true)
  public ExpedienteLifecycleApi.PropertyProfile getPropertyProfile(UUID expedienteId) {
    Expediente e = get(expedienteId);
    return new ExpedienteLifecycleApi.PropertyProfile(
        e.getPropertyCategoryName(),
        e.getPropertySubtypeName(),
        e.getPropertyTypeDetail(),
        e.getOperationType(),
        e.getPropertyReference(),
        e.getPropertyKey(),
        e.getAssignedAdvisorName());
  }

  @Override
  @Transactional(readOnly = true)
  public List<ExpedienteRef> findByProperty(String keyOrReference) {
    if (keyOrReference == null || keyOrReference.isBlank()) {
      return List.of();
    }
    String value = keyOrReference.strip();
    return expedienteRepository.findByPropertyKeyIgnoreCaseOrPropertyReferenceIgnoreCase(value, value).stream().map(ExpedienteService::refOf).toList();
  }

  @Override
  @Transactional(readOnly = true)
  public java.util.Optional<ExpedienteRef> refByFolio(String folio) {
    return folio == null || folio.isBlank() ? java.util.Optional.empty() : expedienteRepository.findByFolio(folio.strip().toUpperCase(java.util.Locale.ROOT)).map(ExpedienteService::refOf);
  }

  @Override
  @Transactional(readOnly = true)
  public java.util.Optional<ExpedienteRef> ref(UUID expedienteId) {
    return expedienteRepository.findById(expedienteId).map(ExpedienteService::refOf);
  }

  private static ExpedienteRef refOf(Expediente e) {
    return new ExpedienteRef(e.getId(), e.getFolio(), e.getOwnerDisplayName(), e.getPropertyKey(), e.getPropertyReference(), e.getAssignedAdvisorId());
  }

  @Override
  @Transactional(readOnly = true)
  public ExpedienteSummary getSummary(UUID expedienteId) {
    Expediente e = get(expedienteId);
    List<ParticipantView> participants = participantsOf(expedienteId).stream().map(ExpedienteService::toView).toList();
    return new ExpedienteSummary(
        e.getId(),
        e.getFolio(),
        e.getOwnerDisplayName(),
        e.getStatus(),
        e.getPersonType(),
        e.getSignerCharacter(),
        e.getAccreditationType(),
        e.isCondominiumRegime(),
        e.getPropertyCaseType(),
        e.getDeclaredLegalStatus(),
        e.getPropertyAddress(),
        e.getCreatedByUserId(),
        e.getAssignedAdvisorId(),
        participants,
        readLegalDetails(e.getLegalDetailsJson()));
  }

  public static ParticipantView toView(ExpedienteParticipant p) {
    ExpedienteParticipant.Details d = p.details();
    return new ParticipantView(
        p.getId(),
        p.getRole().name(),
        p.getFullName(),
        p.getOrdinal(),
        d.nationality(),
        d.idDocumentType(),
        d.idDocumentNumber(),
        d.idDocumentIssuer(),
        d.birthDate(),
        d.civilStatus(),
        d.maritalRegime(),
        d.rfc(),
        d.curp(),
        d.email(),
        d.phone(),
        d.address());
  }

  /** publicaccess publica este evento al emitir la liga; expedientes decide su propia transición. */
  @ApplicationModuleListener
  void on(PublicLinkGenerated event) {
    get(event.expedienteId()).transitionToIfAllowed(ExpedienteStatus.WAITING_PRIVACY);
  }

  /** CC#32: closing avisa que el seguimiento de cierre se completó; el expediente se identifica como "Cerrada". */
  @ApplicationModuleListener
  void on(ClosingCompleted event) {
    expedienteRepository
        .findById(event.expedienteId())
        .ifPresent(e -> e.markClosingCompleted(event.closedOn() != null ? event.closedOn() : LocalDate.now(clock.withZone(MEXICO_CITY))));
  }

  /** CC#32: el cierre se reabrió; deja de mostrarse como "Cerrada" (el historial de closing se conserva). */
  @ApplicationModuleListener
  void on(ClosingReopened event) {
    expedienteRepository.findById(event.expedienteId()).ifPresent(e -> e.markClosingCompleted(null));
  }

  /** privacy publica este evento; expedientes decide su propia transición (ver AGENTS §7). */
  @ApplicationModuleListener
  void on(PrivacyAccepted event) {
    if (event.mainPurposesAccepted()) {
      recordPrivacyAccepted(event.expedienteId());
    }
  }

  /** documents publica esto en cada decisión de revisión; expedientes decide su propia transición. */
  @ApplicationModuleListener
  void on(DocumentReviewed event) {
    recordUnderReview(event.expedienteId());
    if (event.decision() == ReviewDecision.RETURNED || event.decision() == ReviewDecision.REJECTED) {
      recordCorrectionsRequested(event.expedienteId());
    }
  }

  @ApplicationModuleListener
  void on(AllRequiredDocumentsApproved event) {
    recordDocumentsApproved(event.expedienteId());
  }

  @ApplicationModuleListener
  void on(AllRequiredDocumentsUploaded event) {
    markAllRequiredDocumentsUploaded(event.expedienteId());
  }

  /** Corrige la bandera si quedó desfasada (ver PublicExpedienteController#submit). */
  @Transactional
  public void markAllRequiredDocumentsUploaded(UUID expedienteId) {
    get(expedienteId).markAllRequiredDocumentsUploaded();
  }

  /** Una corrección agregó un documento obligatorio que todavía no está aceptado. */
  @ApplicationModuleListener
  void on(RequiredDocumentsReopened event) {
    Expediente expediente = get(event.expedienteId());
    expediente.markRequiredDocumentsPending();
    switch (expediente.getStatus()) {
      case DOCUMENTS_APPROVED, RECEPTION_SIGNED, CONTRACT_PREPARATION, READY_FOR_SIGNATURE ->
          expediente.transitionToIfAllowed(ExpedienteStatus.CORRECTIONS_REQUESTED);
      // Ya los había enviado: sin esto el cliente seguiría viendo "Listo" y
      // nunca subiría los documentos nuevos (p. ej. de un copropietario agregado).
      case DOCUMENTS_RECEIVED, UNDER_REVIEW -> {
        expediente.transitionToIfAllowed(ExpedienteStatus.UNDER_REVIEW);
        expediente.transitionToIfAllowed(ExpedienteStatus.CORRECTIONS_REQUESTED);
      }
      default -> {
        /* aún no se había aprobado la documentación: nada que revertir */
      }
    }
  }

  @ApplicationModuleListener
  void on(ReceptionSigned event) {
    recordReceptionSigned(event.expedienteId());
  }

  @Override
  public void recordPrivacyAccepted(UUID expedienteId) {
    // Idempotente y tolerante a que la liga se haya generado antes de que
    // existiera la transición DRAFT -> WAITING_PRIVACY (ver PublicLinkGenerated):
    // si el expediente sigue en DRAFT, lo avanza igual porque el consentimiento
    // ya ocurrió realmente.
    Expediente expediente = get(expedienteId);
    expediente.transitionToIfAllowed(ExpedienteStatus.WAITING_PRIVACY);
    expediente.transitionToIfAllowed(ExpedienteStatus.WAITING_DOCUMENTS);
  }

  @Override
  public void recordDocumentsSubmitted(UUID expedienteId) {
    get(expedienteId).transitionToIfAllowed(ExpedienteStatus.DOCUMENTS_RECEIVED);
  }

  @Override
  public void recordUnderReview(UUID expedienteId) {
    get(expedienteId).transitionToIfAllowed(ExpedienteStatus.UNDER_REVIEW);
  }

  /**
   * Requiere que el expediente ya esté en UNDER_REVIEW (llamar primero a
   * {@link #recordUnderReview(UUID)}, que es idempotente).
   */
  @Override
  public void recordCorrectionsRequested(UUID expedienteId) {
    get(expedienteId).transitionToIfAllowed(ExpedienteStatus.CORRECTIONS_REQUESTED);
  }

  @Override
  public void recordDocumentsApproved(UUID expedienteId) {
    Expediente expediente = get(expedienteId);
    // Si el personal aceptó (o marcó "No aplica") todo sin que el cliente oprimiera "Enviar" en su
    // liga, el expediente sigue en WAITING_DOCUMENTS: se recorren los pasos intermedios, porque
    // WAITING_DOCUMENTS -> UNDER_REVIEW no es una transición válida y antes se quedaba ahí atorado.
    expediente.transitionToIfAllowed(ExpedienteStatus.DOCUMENTS_RECEIVED);
    // Tras una corrección, el expediente puede venir de CORRECTIONS_REQUESTED.
    expediente.transitionToIfAllowed(ExpedienteStatus.UNDER_REVIEW);
    expediente.transitionToIfAllowed(ExpedienteStatus.DOCUMENTS_APPROVED);
  }

  @Override
  public void recordReceptionSigned(UUID expedienteId) {
    get(expedienteId).transitionToIfAllowed(ExpedienteStatus.RECEPTION_SIGNED);
  }

  @Override
  public void recordContractPreparation(UUID expedienteId) {
    get(expedienteId).transitionToIfAllowed(ExpedienteStatus.CONTRACT_PREPARATION);
  }

  @Override
  public void recordReadyForSignature(UUID expedienteId) {
    Expediente expediente = get(expedienteId);
    // El contrato para firma ya validó que los obligatorios están aceptados: si el expediente se quedó
    // en un paso anterior (sin "Enviar" del cliente, en correcciones o sin firmar la recepción), se recorre.
    expediente.transitionToIfAllowed(ExpedienteStatus.DOCUMENTS_RECEIVED);
    expediente.transitionToIfAllowed(ExpedienteStatus.UNDER_REVIEW);
    expediente.transitionToIfAllowed(ExpedienteStatus.DOCUMENTS_APPROVED);
    expediente.transitionToIfAllowed(ExpedienteStatus.CONTRACT_PREPARATION);
    expediente.transitionToIfAllowed(ExpedienteStatus.READY_FOR_SIGNATURE);
  }

  @Override
  public void recordContractSigned(UUID expedienteId) {
    get(expedienteId).transitionToIfAllowed(ExpedienteStatus.CONTRACT_SIGNED);
  }

  @Override
  public void recordContractSignedExternally(UUID expedienteId) {
    get(expedienteId).markContractSignedExternally();
  }

  @Override
  public void recordContractInvalidated(UUID expedienteId) {
    Expediente expediente = get(expedienteId);
    if (expediente.getStatus() == ExpedienteStatus.READY_FOR_SIGNATURE) {
      expediente.transitionToIfAllowed(ExpedienteStatus.CONTRACT_PREPARATION);
    }
  }

  /**
   * Solo con el contrato de intermediación firmado por todas las partes
   * (CONTRACT_SIGNED) se puede aceptar el inmueble; la máquina de estados
   * lo garantiza.
   */
  /**
   * Control de Cambios #2: el alta (p. ej. presencial) sigue sin el aviso de privacidad firmado.
   * El expediente pasa a recibir documentos y el aviso queda "Pendiente de firma": se firma
   * después en la liga o en papel. El contrato sí sigue pidiendo el aviso firmado.
   */
  public Expediente deferPrivacySignature(UUID expedienteId, String reason, Actor actor) {
    Expediente expediente = get(expedienteId);
    if (expediente.getStatus() != ExpedienteStatus.DRAFT && expediente.getStatus() != ExpedienteStatus.WAITING_PRIVACY) {
      throw new UnprocessableException("PRIVACY_STEP_DONE", "Este expediente ya pasó el paso del aviso de privacidad.");
    }
    String cleaned = reason == null || reason.isBlank() ? null : reason.strip();
    expediente.transitionToIfAllowed(ExpedienteStatus.WAITING_PRIVACY);
    expediente.transitionToIfAllowed(ExpedienteStatus.WAITING_DOCUMENTS);
    events.publishEvent(new PrivacySignatureDeferred(expedienteId, cleaned, actor));
    return expediente;
  }

  public Expediente acceptProperty(UUID expedienteId, Actor actor) {
    Expediente expediente = get(expedienteId);
    if (expediente.getStatus() != ExpedienteStatus.CONTRACT_SIGNED) {
      throw new UnprocessableException(
          "CONTRACT_NOT_SIGNED",
          "Para aceptar el inmueble primero debe estar firmado el contrato de intermediación por todas las partes.");
    }
    expediente.acceptProperty(actor.userId(), clock.instant());
    events.publishEvent(new PropertyAccepted(expedienteId, actor.userId(), actor));
    return expediente;
  }

  public Expediente rejectProperty(UUID expedienteId, Actor actor, String reason) {
    Expediente expediente = get(expedienteId);
    expediente.rejectProperty(actor.userId(), reason, clock.instant());
    events.publishEvent(new PropertyRejected(expedienteId, actor.userId(), reason, actor));
    return expediente;
  }

  public Expediente close(UUID expedienteId) {
    Expediente expediente = get(expedienteId);
    expediente.close();
    return expediente;
  }

  // ---------------------------------------------------------------------
  // Reglas de participantes según tipo de persona
  // ---------------------------------------------------------------------

  /**
   * Persona física: al menos un titular (el primero es OWNER, el resto
   * CO_OWNER) y, si firma un apoderado, al menos un ATTORNEY. Nunca un
   * representante legal. Persona moral: un único OWNER (la sociedad), al
   * menos un LEGAL_REPRESENTATIVE y ningún copropietario ni apoderado.
   */
  static void validateParticipants(PersonType personType, boolean signedByAttorney, List<ParticipantInput> participants) {
    if (participants == null || participants.isEmpty()) {
      throw invalid("Registra al menos un propietario.");
    }
    for (ParticipantInput p : participants) {
      if (p.role() == null || p.fullName() == null || p.fullName().isBlank()) {
        throw invalid("Cada participante debe tener rol y nombre completo.");
      }
      if (p.fullName().toLowerCase(Locale.ROOT).contains("pendiente de captura")) {
        throw invalid("Captura el nombre real de cada participante (no se aceptan nombres provisionales).");
      }
    }
    if (participants.getFirst().role() != ParticipantRole.OWNER) {
      throw invalid("El primer participante debe ser el propietario principal.");
    }
    long owners = participants.stream().filter(p -> p.role() == ParticipantRole.OWNER).count();
    if (owners != 1) {
      throw invalid("Debe haber exactamente un propietario principal; los demás titulares se registran como copropietarios.");
    }
    long legalRepresentatives = participants.stream().filter(p -> p.role() == ParticipantRole.LEGAL_REPRESENTATIVE).count();
    long attorneys = participants.stream().filter(p -> p.role() == ParticipantRole.ATTORNEY).count();
    long coOwners = participants.stream().filter(p -> p.role() == ParticipantRole.CO_OWNER).count();

    if (personType == PersonType.MORAL) {
      if (coOwners > 0 || attorneys > 0) {
        throw invalid(
            "En persona moral el titular es la sociedad y firma su representante legal: no se registran copropietarios ni apoderados.");
      }
      if (legalRepresentatives == 0) {
        throw invalid("Registra al representante legal de la persona moral.");
      }
      for (ParticipantInput p : participants) {
        if (p.role() == ParticipantRole.OWNER && p.details() != null && p.details().civilStatus() != null) {
          throw invalid("Una persona moral no tiene estado civil.");
        }
      }
    } else {
      if (legalRepresentatives > 0) {
        throw invalid("Una persona física no tiene representante legal; si firma otra persona por ella, regístrala como apoderado.");
      }
      if (signedByAttorney && attorneys == 0) {
        throw invalid("Registra al apoderado que firmará en nombre del propietario.");
      }
      if (!signedByAttorney && attorneys > 0) {
        throw invalid("Hay un apoderado registrado: indica que firma un apoderado o elimínalo.");
      }
    }
  }

  static SignerCharacter signerCharacterOf(PersonType personType, boolean signedByAttorney, List<ParticipantInput> participants) {
    if (personType == PersonType.MORAL) {
      return SignerCharacter.REPRESENTANTE_LEGAL;
    }
    if (signedByAttorney) {
      return SignerCharacter.APODERADO;
    }
    long owners = participants.stream().filter(p -> p.role() == ParticipantRole.OWNER || p.role() == ParticipantRole.CO_OWNER).count();
    return owners > 1 ? SignerCharacter.COPROPIETARIO : SignerCharacter.PROPIETARIO;
  }

  static String displayNameOf(PersonType personType, List<ParticipantInput> participants) {
    List<String> owners =
        participants.stream()
            .filter(p -> p.role() == ParticipantRole.OWNER || p.role() == ParticipantRole.CO_OWNER)
            .map(p -> p.fullName().strip())
            .toList();
    if (owners.size() <= 1) {
      return owners.isEmpty() ? "" : owners.getFirst();
    }
    return String.join(", ", owners.subList(0, owners.size() - 1)) + " y " + owners.getLast();
  }

  private void refreshDerivedFields(Expediente expediente) {
    List<ParticipantInput> inputs = participantsOf(expediente.getId()).stream().map(ExpedienteService::toInput).toList();
    Expediente.Configuration current = expediente.configuration();
    expediente.reconfigure(
        new Expediente.Configuration(
            displayNameOf(current.personType(), inputs),
            current.personType(),
            signerCharacterOf(current.personType(), current.signerCharacter() == SignerCharacter.APODERADO, inputs),
            current.accreditationType(),
            current.condominiumRegime(),
            current.propertyCaseType(),
            current.operationType(),
            current.declaredLegalStatus(),
            current.propertyAddress()));
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }

  private static UnprocessableException invalid(String message) {
    return new UnprocessableException("INVALID_PARTICIPANTS", message);
  }

  private static ParticipantInput toInput(ExpedienteParticipant p) {
    return new ParticipantInput(p.getRole(), p.getFullName(), p.details());
  }

  private static ExpedienteParticipant.Details detailsOrEmpty(ExpedienteParticipant.Details details) {
    return details != null ? details : ExpedienteParticipant.Details.empty();
  }

  private ExpedienteParticipant participantOf(UUID expedienteId, UUID participantId) {
    return participantRepository
        .findById(participantId)
        .filter(p -> p.getExpedienteId().equals(expedienteId))
        .orElseThrow(() -> new NotFoundException("Participante", participantId));
  }

  // ---------------------------------------------------------------------
  // Requisitos
  // ---------------------------------------------------------------------

  private List<RequiredDocumentSpec> computeRequirements(Expediente expediente) {
    ManualClientData data = manualDataOf(expediente.getId());
    return DocumentRequirementPolicy.compute(
        new DocumentRequirementPolicy.Input(
            participantsOf(expediente.getId()),
            expediente.getSignerCharacter(),
            expediente.getPersonType(),
            expediente.getAccreditationType(),
            expediente.isCondominiumRegime(),
            expediente.getPropertyCaseType(),
            data.getCivilStatus(),
            isLand(expediente)));
  }

  /** Categoría «Terrenos» del catálogo (V037). */
  private static final UUID LAND_CATEGORY_ID = UUID.fromString("00000000-0000-0000-0026-0000000000c5");

  /** Terreno sin construcción según su clasificación: categoría «Terrenos» o subcategoría «Terreno …». */
  static boolean isLand(Expediente e) {
    if (LAND_CATEGORY_ID.equals(e.getPropertyCategoryId())) {
      return true;
    }
    String subtype = e.getPropertySubtypeName();
    return subtype != null && subtype.toLowerCase(Locale.ROOT).startsWith("terreno");
  }

  /**
   * documents escucha este evento (en la creación y tras cada corrección) y
   * es idempotente: actualiza la bandera de obligatorio de los documentos que
   * ya existen y deja como no obligatorios los que dejaron de aplicar.
   */
  private void publishRequirements(Expediente expediente) {
    events.publishEvent(new ExpedienteRequirementsChanged(expediente.getId(), computeRequirements(expediente)));
  }

  // ---------------------------------------------------------------------
  // Historial de cambios
  // ---------------------------------------------------------------------

  private static Map<String, String> withoutSuggestedPrice(Map<String, String> snapshot) {
    Map<String, String> copy = new LinkedHashMap<>(snapshot);
    copy.remove(ManualClientData.SUGGESTED_PRICE_FIELD);
    return copy;
  }

  private void recordChanges(
      Expediente expediente, String section, Map<String, String> before, Map<String, String> after, Actor actor, String reason) {
    recordChanges(expediente, section, before, after, actor, reason, true);
  }

  /** contractRelevant = false: queda en el historial pero no invalida el contrato (p. ej. CC#34). */
  private void recordChanges(
      Expediente expediente,
      String section,
      Map<String, String> before,
      Map<String, String> after,
      Actor actor,
      String reason,
      boolean contractRelevant) {
    Instant now = clock.instant();
    List<String> changed = new ArrayList<>();
    java.util.Set<String> keys = new java.util.LinkedHashSet<>(before.keySet());
    keys.addAll(after.keySet());
    for (String field : keys) {
      String oldValue = emptyToNull(before.get(field));
      String newValue = emptyToNull(after.get(field));
      if (!Objects.equals(oldValue, newValue)) {
        changeRepository.save(
            new ExpedienteChange(expediente.getId(), now, actor, section, field, oldValue, newValue, emptyToNull(reason)));
        changed.add(field);
      }
    }
    if (!changed.isEmpty()) {
      events.publishEvent(
          new ExpedienteDataCorrected(expediente.getId(), actor, section, List.copyOf(changed), emptyToNull(reason), contractRelevant));
    }
  }

  private static Map<String, String> configurationSnapshot(Expediente e) {
    Map<String, String> values = new LinkedHashMap<>();
    values.put("Titular(es)", e.getOwnerDisplayName());
    values.put("Tipo de persona", e.getPersonType() == PersonType.MORAL ? "Persona moral" : "Persona física");
    values.put("Firma", signerLabel(e.getSignerCharacter()));
    values.put(
        "Acreditación de la propiedad",
        e.getAccreditationType() == AccreditationType.ESCRITURA_PUBLICA ? "Escritura pública" : "Contrato privado");
    values.put("Régimen de condominio", e.isCondominiumRegime() ? "Sí" : "No");
    values.put("Tipo de inmueble", e.propertyTypeLabel() != null ? e.propertyTypeLabel() : propertyLabel(e.getPropertyCaseType()));
    values.put("Operación", e.getOperationType() == OperationType.RENT ? "Renta" : "Venta");
    values.put("Situación jurídica declarada", e.getDeclaredLegalStatus().name());
    values.put("Domicilio del inmueble", e.getPropertyAddress());
    return values;
  }

  private static Map<String, String> participantSnapshot(ExpedienteParticipant p) {
    ExpedienteParticipant.Details d = p.details();
    Map<String, String> values = new LinkedHashMap<>();
    values.put("Rol", roleLabel(p.getRole()));
    values.put("Nombre completo", p.getFullName());
    values.put("Nacionalidad", d.nationality());
    values.put("Identificación", d.idDocumentType() == null ? null : d.idDocumentType().name());
    values.put("Folio de identificación", d.idDocumentNumber());
    values.put("Emisor de identificación", d.idDocumentIssuer());
    values.put("Fecha de nacimiento", d.birthDate() == null ? null : d.birthDate().toString());
    values.put("Estado civil", d.civilStatus() == null ? null : d.civilStatus().name());
    values.put("Régimen matrimonial", d.maritalRegime() == null ? null : d.maritalRegime().name());
    values.put("RFC", d.rfc());
    values.put("CURP", d.curp());
    values.put("Correo electrónico", d.email());
    values.put("Teléfono", d.phone());
    values.put("Domicilio", d.address());
    return values;
  }

  /** Aplana los datos legales a "ruta" -> valor, para registrar solo los campos que cambiaron. */
  private Map<String, String> flatten(LegalDetails details) {
    Map<String, String> values = new LinkedHashMap<>();
    flattenInto("", objectMapper.valueToTree(details == null ? LegalDetails.empty() : details), values);
    return values;
  }

  private static void flattenInto(String prefix, JsonNode node, Map<String, String> out) {
    if (node == null || node.isNull()) {
      return;
    }
    if (node.isObject()) {
      node.fields().forEachRemaining(e -> flattenInto(prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey(), e.getValue(), out));
    } else if (node.isArray()) {
      out.put(prefix, node.toString());
    } else {
      out.put(prefix, node.asText());
    }
  }

  private LegalDetails readLegalDetails(String json) {
    if (json == null || json.isBlank()) {
      return LegalDetails.empty();
    }
    try {
      return objectMapper.readValue(json, LegalDetails.class);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Datos legales del expediente ilegibles", e);
    }
  }

  private String writeLegalDetails(LegalDetails details) {
    try {
      return objectMapper.writeValueAsString(details);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudieron serializar los datos legales", e);
    }
  }

  private static String emptyToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }

  static String roleLabel(ParticipantRole role) {
    return switch (role) {
      case OWNER -> "Propietario";
      case CO_OWNER -> "Copropietario";
      case ATTORNEY -> "Apoderado";
      case LEGAL_REPRESENTATIVE -> "Representante legal";
    };
  }

  private static String signerLabel(SignerCharacter signer) {
    return switch (signer) {
      case PROPIETARIO -> "Propietario";
      case COPROPIETARIO -> "Copropietarios";
      case APODERADO -> "Apoderado";
      case REPRESENTANTE_LEGAL -> "Representante legal";
    };
  }

  private static String propertyLabel(PropertyCaseType type) {
    return switch (type) {
      case HOUSING -> "Casa";
      case DEPARTMENT -> "Departamento";
      case RESIDENTIAL_LAND -> "Terreno";
      case COMMERCIAL -> "Comercial";
    };
  }

  private String generateFolio() {
    long seq = expedienteRepository.nextFolioSequenceValue();
    return "EXP-%d-%06d".formatted(Year.now(clock).getValue(), seq);
  }
}
