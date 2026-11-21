package com.c21genera.leads.application;

import com.c21genera.expedientes.ExpedienteLifecycleApi;
import com.c21genera.expedientes.ExpedienteLifecycleApi.ExpedienteRef;
import com.c21genera.identity.CurrentUser;
import com.c21genera.leads.application.PropertyService.CapturedFilter;
import com.c21genera.leads.application.PropertyService.PropertyView;
import com.c21genera.leads.domain.ExpedienteListingLink;
import com.c21genera.leads.infrastructure.ExpedienteListingLinkRepository;
import com.c21genera.shared.domain.ConflictException;
import com.c21genera.shared.domain.NotFoundException;
import com.c21genera.shared.domain.UnprocessableException;
import com.c21genera.shared.security.ExpedienteAccessPolicy;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Control de Cambios #54: vincula cada expediente con su propiedad del CRM y, a través de ella, con
 * su publicación de Century 21 en 21Online.
 *
 * <ul>
 *   <li>El tipo de captación (exclusiva / en opción) se lee de la publicación (campo tipoDeContrato de
 *       21Online). Si no viene, se muestra "pendiente de verificar" hasta que alguien registre una
 *       verificación manual; nunca se supone.
 *   <li>Las diferencias (publicación en opción frente al contrato de Genera, que es en exclusiva; o
 *       verificación manual distinta de la publicación) solo se señalan: no se cambia ni el contrato
 *       ni la publicación.
 *   <li>Si la propiedad ya está ligada a otro expediente se advierte y solo se guarda si se confirma.
 *   <li>Consultar: quien ve el expediente (el asesor los suyos; gerencia y directivos todos). Crear o
 *       cambiar el vínculo: además EXPEDIENT_EDIT o PROPERTY_MANAGE (por confirmar con C21 Genera).
 * </ul>
 */
@Service
@Transactional
public class ExpedienteListingService {

  /** El contrato de comisión mercantil de Genera es siempre en exclusiva (ver ContractTemplate). */
  static final String GENERA_CONTRACT_MODALITY = ExpedienteListingLink.EXCLUSIVA;

  private final ExpedienteListingLinkRepository links;
  private final PropertyService properties;
  private final ExpedienteLifecycleApi expedientes;
  private final ExpedienteAccessPolicy accessPolicy;
  private final Clock clock;

  public ExpedienteListingService(
      ExpedienteListingLinkRepository links,
      PropertyService properties,
      ExpedienteLifecycleApi expedientes,
      ExpedienteAccessPolicy accessPolicy,
      Clock clock) {
    this.links = links;
    this.properties = properties;
    this.expedientes = expedientes;
    this.accessPolicy = accessPolicy;
    this.clock = clock;
  }

  /** Resumen de la propiedad del CRM para confirmar que es la correcta. */
  public record PropertyCard(
      UUID id,
      Long online21Id,
      String headline,
      String operation,
      String status,
      String propertyTypeLabel,
      String location,
      String advisorName,
      String origin,
      // tipoDeContrato tal como viene de la publicación: EXCLUSIVA, OPCION o null (no lo trae).
      String publicationCaptationType,
      // Otros expedientes ya ligados a esta propiedad (para advertir duplicados).
      List<ExpedienteCard> linkedExpedientes) {}

  public record ExpedienteCard(UUID id, String folio, String propertyName, String propertyKey, String ownerName) {}

  /**
   * captationStatus: PUBLICATION (lo dice la publicación), VERIFIED (verificación manual) o PENDING
   * (no se ha podido comprobar). differences: avisos para revisión, nunca cambios automáticos.
   */
  public record LinkView(
      UUID expedienteId,
      String expedienteFolio,
      String propertyName,
      String propertyKey,
      boolean linked,
      PropertyCard property,
      String publicationUrl,
      String captationType,
      String captationStatus,
      String verifiedCaptationType,
      String verifiedByName,
      Instant verifiedAt,
      String linkedByName,
      Instant linkedAt,
      List<String> differences,
      boolean canEdit) {}

  public record LinkRequest(UUID crmPropertyId, String publicationUrl, boolean confirmDuplicate) {}

  @Transactional(readOnly = true)
  public LinkView view(UUID expedienteId, CurrentUser user) {
    accessPolicy.requireAccess(expedienteId, user.id(), user.permissions());
    ExpedienteRef ref = ref(expedienteId);
    Optional<ExpedienteListingLink> link = links.findByExpedienteId(expedienteId);
    if (link.isEmpty()) {
      return new LinkView(
          expedienteId,
          ref.folio(),
          ref.propertyReference(),
          ref.propertyKey(),
          false,
          null,
          null,
          null,
          "PENDING",
          null,
          null,
          null,
          null,
          null,
          List.of(),
          canEdit(user));
    }
    ExpedienteListingLink l = link.get();
    PropertyCard card = card(properties.get(l.getCrmPropertyId(), user), expedienteId);
    String fromPublication = card.publicationCaptationType();
    String verified = l.getVerifiedCaptationType();
    String captation = fromPublication != null ? fromPublication : verified;
    String status = fromPublication != null ? "PUBLICATION" : verified != null ? "VERIFIED" : "PENDING";
    List<String> differences = new ArrayList<>();
    if (fromPublication != null && verified != null && !fromPublication.equals(verified)) {
      differences.add(
          "La verificación manual («"
              + label(verified)
              + "») no coincide con lo que indica la publicación en 21Online («"
              + label(fromPublication)
              + "»).");
    }
    if (captation != null && !GENERA_CONTRACT_MODALITY.equals(captation)) {
      differences.add(
          "La publicación indica «"
              + label(captation)
              + "», pero el contrato de Genera se prepara en exclusiva. Revisa el caso; no se cambió nada automáticamente.");
    }
    if (!card.linkedExpedientes().isEmpty()) {
      differences.add(
          "Esta propiedad también está vinculada a: "
              + String.join(", ", card.linkedExpedientes().stream().map(ExpedienteCard::folio).toList())
              + ". Confirma cuál expediente corresponde.");
    }
    return new LinkView(
        expedienteId,
        ref.folio(),
        ref.propertyReference(),
        ref.propertyKey(),
        true,
        card,
        l.getPublicationUrl(),
        captation,
        status,
        verified,
        l.getVerifiedByName(),
        l.getVerifiedAt(),
        l.getLinkedByName(),
        l.getLinkedAt(),
        differences,
        canEdit(user));
  }

  /** Propiedades del CRM que coinciden con la búsqueda (título, domicilio, ID de 21Online...). */
  @Transactional(readOnly = true)
  public List<PropertyCard> candidates(UUID expedienteId, String query, CurrentUser user) {
    accessPolicy.requireAccess(expedienteId, user.id(), user.permissions());
    boolean typed = query != null && !query.isBlank();
    List<PropertyView> found = typed ? search(query.strip(), user) : List.of();
    if (!typed) {
      ExpedienteRef ref = ref(expedienteId);
      if (ref.propertyReference() != null) {
        found = search(ref.propertyReference(), user);
      }
      if (found.isEmpty()) {
        // Sin coincidencias con el nombre del expediente: lo más reciente, para elegir a mano.
        found = search(null, user);
      }
    }
    return found.stream().map(p -> card(p, expedienteId)).toList();
  }

  private List<PropertyView> search(String query, CurrentUser user) {
    return properties.search(new CapturedFilter(query, null, null, null, null, null, null, null, null, 1, 10), user).captured();
  }

  public LinkView link(UUID expedienteId, LinkRequest request, CurrentUser user) {
    accessPolicy.requireAccess(expedienteId, user.id(), user.permissions());
    requireEdit(user);
    if (request.crmPropertyId() == null) {
      throw new UnprocessableException("LISTING_PROPERTY_REQUIRED", "Elige la propiedad del CRM que corresponde a este expediente.");
    }
    String url = request.publicationUrl();
    if (url != null && !url.isBlank() && !url.strip().toLowerCase(Locale.ROOT).matches("^https?://\\S+$")) {
      throw new UnprocessableException("LISTING_URL_INVALID", "La liga de la publicación debe empezar con http:// o https://.");
    }
    PropertyView property = properties.get(request.crmPropertyId(), user);
    List<ExpedienteListingLink> others =
        links.findByCrmPropertyId(property.id()).stream().filter(l -> !l.getExpedienteId().equals(expedienteId)).toList();
    if (!others.isEmpty() && !request.confirmDuplicate()) {
      String folios =
          String.join(
              ", ",
              others.stream().map(l -> expedientes.ref(l.getExpedienteId()).map(ExpedienteRef::folio).orElse("otro expediente")).toList());
      throw new ConflictException(
          "LISTING_ALREADY_LINKED",
          "Esta propiedad ya está vinculada al expediente " + folios + ". Revisa el caso; si de verdad corresponde a ambos, confirma para guardar.");
    }
    Instant now = clock.instant();
    ExpedienteListingLink link =
        links
            .findByExpedienteId(expedienteId)
            .map(
                l -> {
                  l.relink(property.id(), url, user.id(), user.name(), now);
                  return l;
                })
            .orElseGet(() -> new ExpedienteListingLink(expedienteId, property.id(), url, user.id(), user.name(), now));
    links.save(link);
    return view(expedienteId, user);
  }

  /** Verificación manual del tipo de captación (vacío = quitarla). */
  public LinkView verify(UUID expedienteId, String captationType, CurrentUser user) {
    accessPolicy.requireAccess(expedienteId, user.id(), user.permissions());
    requireEdit(user);
    ExpedienteListingLink link =
        links
            .findByExpedienteId(expedienteId)
            .orElseThrow(() -> new UnprocessableException("LISTING_NOT_LINKED", "Primero vincula el expediente con su propiedad del CRM."));
    boolean clearing = captationType == null || captationType.isBlank();
    String type = clearing ? null : normalize(captationType);
    if (!clearing && type == null) {
      throw new UnprocessableException("LISTING_CAPTATION_INVALID", "El tipo de captación debe ser «Exclusiva» o «En opción».");
    }
    link.verify(type, user.name(), clock.instant());
    return view(expedienteId, user);
  }

  public void unlink(UUID expedienteId, CurrentUser user) {
    accessPolicy.requireAccess(expedienteId, user.id(), user.permissions());
    requireEdit(user);
    links.findByExpedienteId(expedienteId).ifPresent(links::delete);
  }

  /** Expedientes vinculados a una propiedad del CRM que el usuario puede ver. */
  @Transactional(readOnly = true)
  public List<ExpedienteCard> expedientesOf(UUID crmPropertyId, CurrentUser user) {
    properties.get(crmPropertyId, user);
    return links.findByCrmPropertyId(crmPropertyId).stream()
        .filter(l -> accessPolicy.canAccess(l.getExpedienteId(), user.id(), user.permissions()))
        .map(l -> expedientes.ref(l.getExpedienteId()).map(this::expedienteCard).orElse(null))
        .filter(Objects::nonNull)
        .toList();
  }

  // ---------------------------------------------------------------------------

  private PropertyCard card(PropertyView p, UUID currentExpediente) {
    var d = p.data();
    List<ExpedienteCard> others =
        links.findByCrmPropertyId(p.id()).stream()
            .filter(l -> !l.getExpedienteId().equals(currentExpediente))
            .map(l -> expedientes.ref(l.getExpedienteId()).map(this::expedienteCard).orElse(null))
            .filter(Objects::nonNull)
            .toList();
    String location = String.join(", ", Stream.of(d.neighborhood(), d.municipality()).filter(s -> s != null && !s.isBlank()).toList());
    return new PropertyCard(
        p.id(),
        p.online21Id(),
        d.headline(),
        d.operation(),
        d.status(),
        p.propertyTypeLabel(),
        location,
        p.advisor() == null ? null : p.advisor().name(),
        p.origin(),
        normalize(d.contractType()),
        others);
  }

  private ExpedienteCard expedienteCard(ExpedienteRef r) {
    return new ExpedienteCard(r.id(), r.folio(), r.propertyReference(), r.propertyKey(), r.ownerDisplayName());
  }

  private ExpedienteRef ref(UUID expedienteId) {
    return expedientes.ref(expedienteId).orElseThrow(() -> new NotFoundException("Expediente", expedienteId));
  }

  private static boolean canEdit(CurrentUser user) {
    return user.hasPermission("PROPERTY_VIEW") && (user.hasPermission("EXPEDIENT_EDIT") || user.hasPermission("PROPERTY_MANAGE"));
  }

  private static void requireEdit(CurrentUser user) {
    if (!canEdit(user)) {
      throw new AccessDeniedException("Tu usuario no puede vincular expedientes con propiedades.");
    }
  }

  /** "exclusiva", "Exclusiva", "EXCLUSIVA" → EXCLUSIVA; "opcion", "opción", "En opción" → OPCION; otro → null. */
  static String normalize(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    String plain = Normalizer.normalize(raw, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).strip();
    if (plain.contains("exclusiv")) {
      return ExpedienteListingLink.EXCLUSIVA;
    }
    if (plain.contains("opcion")) {
      return ExpedienteListingLink.OPCION;
    }
    return null;
  }

  static String label(String type) {
    return ExpedienteListingLink.OPCION.equals(type)
        ? "En opción"
        : ExpedienteListingLink.EXCLUSIVA.equals(type) ? "Exclusiva" : "Sin dato";
  }
}
