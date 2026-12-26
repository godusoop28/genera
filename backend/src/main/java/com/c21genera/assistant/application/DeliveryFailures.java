package com.c21genera.assistant.application;

import com.c21genera.assistant.infrastructure.MessageRepository;
import com.c21genera.leads.LeadIntake;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Meta puede aceptar un envío y avisar segundos después que no lo entregó: aquí se corrige lo que
 * muestran la conversación y el lead. Los avisos a asesores recientes se recuerdan en memoria (un
 * solo proceso); si el servidor se reinicia justo en medio, solo se pierde esa corrección.
 */
@Service
public class DeliveryFailures {

  private static final int MAX_NOTICES = 500;

  private final MessageRepository messages;
  private final LeadIntake leads;
  private final Map<String, UUID> notices =
      new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, UUID> eldest) {
          return size() > MAX_NOTICES;
        }
      };

  DeliveryFailures(MessageRepository messages, LeadIntake leads) {
    this.messages = messages;
    this.leads = leads;
  }

  void noticeSent(String messageId, UUID leadId) {
    if (messageId != null) {
      synchronized (notices) {
        notices.put(messageId, leadId);
      }
    }
  }

  @Transactional
  public void failed(String messageId, String reason) {
    messages.findByExternalId(messageId).ifPresent(m -> m.failed(reason, true));
    UUID leadId;
    synchronized (notices) {
      leadId = notices.remove(messageId);
    }
    if (leadId != null) {
      leads.recordAdvisorNotice(leadId, false, reason);
    }
  }
}
