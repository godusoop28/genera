package com.c21genera.assistant.infrastructure;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Al arrancar conecta las cuentas de WhatsApp configuradas con la app de Meta.
 * Verificar el webhook no basta: cada cuenta debe estar suscrita a la app para
 * que sus mensajes lleguen a Genera. También registra ahí las plantillas de aviso
 * al asesor si faltan (Meta las revisa antes de permitir usarlas).
 */
@Component
class WhatsAppAccountSubscriber {

  private static final Logger log = LoggerFactory.getLogger(WhatsAppAccountSubscriber.class);

  private final WhatsAppCloudClient whatsApp;
  private final List<String> accountIds;

  WhatsAppAccountSubscriber(WhatsAppCloudClient whatsApp, @Value("${app.whatsapp.business-account-ids:}") List<String> accountIds) {
    this.whatsApp = whatsApp;
    this.accountIds = accountIds.stream().map(String::trim).filter(id -> !id.isEmpty()).toList();
  }

  @EventListener(ApplicationReadyEvent.class)
  void subscribe() {
    if (accountIds.isEmpty() || !whatsApp.canSend()) {
      return;
    }
    // En segundo plano: una demora de Meta no debe retrasar el arranque.
    Thread.ofVirtual().name("whatsapp-subscribe").start(() -> accountIds.forEach(id -> {
      subscribe(id);
      whatsApp.ensureAdvisorTemplates(id);
    }));
  }

  void subscribe(String accountId) {
    WhatsAppCloudClient.SendResult result = whatsApp.subscribeAccount(accountId);
    if (result.ok()) {
      log.info("WhatsApp: cuenta {} conectada; sus mensajes llegarán a Genera", accountId);
    } else {
      log.warn("WhatsApp: no se pudo conectar la cuenta {}: {}", accountId, result.error());
    }
  }
}
