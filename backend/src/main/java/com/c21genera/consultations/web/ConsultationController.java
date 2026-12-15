package com.c21genera.consultations.web;

import com.c21genera.consultations.application.ConsultationService;
import com.c21genera.consultations.application.ConsultationService.SelectableDocument;
import com.c21genera.consultations.domain.ConsultationMessage;
import com.c21genera.identity.CurrentUser;
import com.c21genera.shared.security.ExpedienteAccessPolicy;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Control de Cambios #57: "Consultar con IA". Exige el permiso de directivos y acceso al expediente en cada llamada. */
@RestController
@RequestMapping("/api/v1/internal/expedientes/{expedienteId}/ai-consultation")
@PreAuthorize("hasAuthority('DOCUMENT_AI_CONSULT')")
public class ConsultationController {

  private final ConsultationService service;
  private final ExpedienteAccessPolicy accessPolicy;

  public ConsultationController(ConsultationService service, ExpedienteAccessPolicy accessPolicy) {
    this.service = service;
    this.accessPolicy = accessPolicy;
  }

  public record MessageResponse(
      UUID id, ConsultationMessage.Role role, ConsultationMessage.Status status, String content, List<String> documents, String error, Instant createdAt) {

    static MessageResponse from(ConsultationMessage m) {
      return new MessageResponse(m.getId(), m.getRole(), m.getStatus(), m.getContent(), m.documentList(), m.getError(), m.getCreatedAt());
    }
  }

  /** available: si la IA está configurada en el servidor. */
  public record ConsultationResponse(boolean available, int maxDocuments, List<SelectableDocument> documents, List<MessageResponse> messages) {}

  public record AskRequest(String question, List<UUID> documentIds) {}

  @GetMapping
  public ConsultationResponse get(@PathVariable UUID expedienteId, @AuthenticationPrincipal Jwt jwt) {
    CurrentUser user = requireAccess(expedienteId, jwt);
    return response(expedienteId, user);
  }

  @PostMapping
  @ResponseStatus(HttpStatus.ACCEPTED)
  public ConsultationResponse ask(@PathVariable UUID expedienteId, @RequestBody AskRequest request, @AuthenticationPrincipal Jwt jwt) {
    CurrentUser user = requireAccess(expedienteId, jwt);
    service.ask(expedienteId, request.question(), request.documentIds(), user.toActor());
    return response(expedienteId, user);
  }

  /** Borra la conversación propia (no toca ningún documento). */
  @DeleteMapping
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void clear(@PathVariable UUID expedienteId, @AuthenticationPrincipal Jwt jwt) {
    service.clear(expedienteId, requireAccess(expedienteId, jwt).id());
  }

  private ConsultationResponse response(UUID expedienteId, CurrentUser user) {
    return new ConsultationResponse(
        service.available(),
        ConsultationService.MAX_DOCUMENTS,
        service.selectable(expedienteId),
        service.messages(expedienteId, user.id()).stream().map(MessageResponse::from).toList());
  }

  private CurrentUser requireAccess(UUID expedienteId, Jwt jwt) {
    CurrentUser user = CurrentUser.from(jwt);
    accessPolicy.requireAccess(expedienteId, user.id(), user.permissions());
    return user;
  }
}
