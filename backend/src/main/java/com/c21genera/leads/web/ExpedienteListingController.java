package com.c21genera.leads.web;

import com.c21genera.identity.CurrentUser;
import com.c21genera.leads.application.ExpedienteListingService;
import com.c21genera.leads.application.ExpedienteListingService.ExpedienteCard;
import com.c21genera.leads.application.ExpedienteListingService.LinkRequest;
import com.c21genera.leads.application.ExpedienteListingService.LinkView;
import com.c21genera.leads.application.ExpedienteListingService.PropertyCard;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Control de Cambios #54: vínculo expediente ↔ propiedad del CRM ↔ publicación de Century 21. */
@RestController
public class ExpedienteListingController {

  private final ExpedienteListingService service;

  public ExpedienteListingController(ExpedienteListingService service) {
    this.service = service;
  }

  public record LinkBody(UUID crmPropertyId, @Size(max = 500) String publicationUrl, Boolean confirmDuplicate) {}

  public record VerifyBody(@Size(max = 16) String captationType) {}

  @GetMapping("/api/v1/internal/expedientes/{expedienteId}/listing")
  @PreAuthorize("hasAnyAuthority('EXPEDIENT_VIEW_ALL', 'EXPEDIENT_VIEW_OWN') and hasAuthority('PROPERTY_VIEW')")
  public LinkView get(@PathVariable UUID expedienteId, @AuthenticationPrincipal Jwt jwt) {
    return service.view(expedienteId, CurrentUser.from(jwt));
  }

  @GetMapping("/api/v1/internal/expedientes/{expedienteId}/listing/candidates")
  @PreAuthorize("hasAnyAuthority('EXPEDIENT_VIEW_ALL', 'EXPEDIENT_VIEW_OWN') and hasAuthority('PROPERTY_VIEW')")
  public List<PropertyCard> candidates(
      @PathVariable UUID expedienteId, @RequestParam(required = false) String q, @AuthenticationPrincipal Jwt jwt) {
    return service.candidates(expedienteId, q, CurrentUser.from(jwt));
  }

  @PutMapping("/api/v1/internal/expedientes/{expedienteId}/listing")
  @PreAuthorize("hasAuthority('PROPERTY_VIEW') and hasAnyAuthority('EXPEDIENT_EDIT', 'PROPERTY_MANAGE')")
  public LinkView link(@PathVariable UUID expedienteId, @Valid @RequestBody LinkBody body, @AuthenticationPrincipal Jwt jwt) {
    return service.link(
        expedienteId,
        new LinkRequest(body.crmPropertyId(), body.publicationUrl(), Boolean.TRUE.equals(body.confirmDuplicate())),
        CurrentUser.from(jwt));
  }

  @PutMapping("/api/v1/internal/expedientes/{expedienteId}/listing/verification")
  @PreAuthorize("hasAuthority('PROPERTY_VIEW') and hasAnyAuthority('EXPEDIENT_EDIT', 'PROPERTY_MANAGE')")
  public LinkView verify(@PathVariable UUID expedienteId, @Valid @RequestBody VerifyBody body, @AuthenticationPrincipal Jwt jwt) {
    return service.verify(expedienteId, body.captationType(), CurrentUser.from(jwt));
  }

  @DeleteMapping("/api/v1/internal/expedientes/{expedienteId}/listing")
  @PreAuthorize("hasAuthority('PROPERTY_VIEW') and hasAnyAuthority('EXPEDIENT_EDIT', 'PROPERTY_MANAGE')")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void unlink(@PathVariable UUID expedienteId, @AuthenticationPrincipal Jwt jwt) {
    service.unlink(expedienteId, CurrentUser.from(jwt));
  }

  @GetMapping("/api/v1/internal/properties/{propertyId}/expedientes")
  @PreAuthorize("hasAuthority('PROPERTY_VIEW')")
  public List<ExpedienteCard> expedientesOfProperty(@PathVariable UUID propertyId, @AuthenticationPrincipal Jwt jwt) {
    return service.expedientesOf(propertyId, CurrentUser.from(jwt));
  }
}
