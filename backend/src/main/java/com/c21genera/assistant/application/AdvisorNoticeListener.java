package com.c21genera.assistant.application;

import com.c21genera.assistant.infrastructure.ConversationRepository;
import com.c21genera.assistant.infrastructure.WhatsAppCloudClient;
import com.c21genera.assistant.infrastructure.WhatsAppCloudClient.SendResult;
import com.c21genera.leads.LeadIntake;
import com.c21genera.online21.PropertyCatalog;
import com.c21genera.online21.PropertyDossier;
import com.c21genera.shared.events.LeadEvents.LeadAssigned;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Avisa por WhatsApp al asesor cuando se le asigna un lead, con la ficha técnica en PDF de la
 * propiedad. Usa la plantilla aprobada (llega siempre). Si Meta aún no la aprueba, manda texto libre,
 * que solo llega si el asesor le escribió al bot en las últimas 24 h; en esa ventana va también la
 * foto. El resultado queda en el historial del lead.
 */
@Component
class AdvisorNoticeListener {

  private static final Logger log = LoggerFactory.getLogger(AdvisorNoticeListener.class);
  /** WhatsApp cierra la ventana a las 24 h; se deja margen. */
  private static final Duration WINDOW = Duration.ofHours(24).minusMinutes(5);

  private final WhatsAppCloudClient whatsApp;
  private final LeadIntake leads;
  private final PropertyDossier dossier;
  private final PropertyCatalog catalog;
  private final ConversationRepository conversations;
  private final DeliveryFailures failures;
  private final Clock clock;

  AdvisorNoticeListener(
      WhatsAppCloudClient whatsApp, LeadIntake leads, PropertyDossier dossier, PropertyCatalog catalog, ConversationRepository conversations, DeliveryFailures failures, Clock clock) {
    this.failures = failures;
    this.whatsApp = whatsApp;
    this.leads = leads;
    this.dossier = dossier;
    this.catalog = catalog;
    this.conversations = conversations;
    this.clock = clock;
  }

  @ApplicationModuleListener
  void on(LeadAssigned event) {
    if (event.advisorWhatsapp() == null || event.advisorWhatsapp().isBlank()) {
      return;
    }
    if (!whatsApp.canSend()) {
      leads.recordAdvisorNotice(event.leadId(), false, "WhatsApp Cloud API no está configurada");
      return;
    }
    String to = event.advisorWhatsapp().replaceAll("\\D", "");
    SendResult result = send(event, to);
    if (result.ok()) {
      failures.noticeSent(result.messageId(), event.leadId());
    } else {
      log.warn("Aviso al asesor no enviado (lead {}): {}", event.leadId(), result.error());
    }
    leads.recordAdvisorNotice(event.leadId(), result.ok(), result.error());
  }

  private SendResult send(LeadAssigned event, String to) {
    Long property = event.propertyOnline21Id();
    byte[] sheet = property == null ? null : sheetOf(property);
    String fileId = sheet == null ? null : whatsApp.uploadPdf(sheet);
    String fileName = "Ficha-" + property + ".pdf";
    boolean open = windowOpen(to);

    if (fileId != null) {
      SendResult result = whatsApp.sendAdvisorTemplate(to, event.templateParams(), fileId, fileName);
      if (result.ok() || result.uncertain()) {
        photo(open && result.ok(), to, property);
        return result;
      }
    }
    SendResult result = whatsApp.sendAdvisorTemplate(to, event.templateParams(), null, null);
    if (result.uncertain() || (!open && !result.ok())) {
      return result.uncertain()
          ? result
          : new SendResult(false, null, result.error() + ". Tampoco se pudo mandar como mensaje normal: el asesor no le ha escrito al bot en las últimas 24 h", false, false);
    }
    if (!result.ok()) {
      result = whatsApp.sendText(to, event.notice());
    }
    if (open && result.ok()) {
      photo(true, to, property);
      if (fileId != null) {
        whatsApp.sendDocument(to, fileId, fileName);
      }
    }
    return result;
  }

  private void photo(boolean allowed, String to, Long property) {
    if (allowed && property != null) {
      catalog.cached(property).filter(p -> p.photoUrl() != null).ifPresent(p -> whatsApp.sendPhoto(to, p.title(), p.photoUrl()));
    }
  }

  /** null si la propiedad no está en 21Online o no se pudo generar: el aviso sale sin PDF. */
  private byte[] sheetOf(long property) {
    try {
      return dossier.sheet(property, PropertyDossier.SheetVariant.ADVISOR).orElse(null);
    } catch (RuntimeException e) {
      log.warn("No se pudo generar la ficha de la propiedad {} para el aviso ({})", property, e.getClass().getSimpleName());
      return null;
    }
  }

  private boolean windowOpen(String to) {
    String last10 = to.length() > 10 ? to.substring(to.length() - 10) : to;
    Instant since = clock.instant().minus(WINDOW);
    return conversations.findByWaIdIn(List.of("521" + last10, "52" + last10, to)).stream().anyMatch(c -> c.getLastInboundAt() != null && c.getLastInboundAt().isAfter(since));
  }
}
