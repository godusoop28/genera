package com.c21genera.assistant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.c21genera.assistant.domain.ConversationMessage;
import com.c21genera.assistant.infrastructure.MessageRepository;
import com.c21genera.leads.LeadIntake;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DeliveryFailuresTest {

  @Test
  void correctsTheConversationAndTheLead() {
    MessageRepository messages = mock(MessageRepository.class);
    LeadIntake leads = mock(LeadIntake.class);
    DeliveryFailures failures = new DeliveryFailures(messages, leads);
    ConversationMessage m = new ConversationMessage(UUID.randomUUID(), 1, ConversationMessage.Role.BOT, "Hola", "wamid.1", ConversationMessage.Status.SENT, Instant.now());
    when(messages.findByExternalId("wamid.1")).thenReturn(Optional.of(m));
    when(messages.findByExternalId("wamid.2")).thenReturn(Optional.empty());

    failures.failed("wamid.1", "No entregado");
    assertThat(m.getStatus()).isEqualTo(ConversationMessage.Status.FAILED);

    UUID lead = UUID.randomUUID();
    failures.noticeSent("wamid.2", lead);
    failures.failed("wamid.2", "No entregado");
    failures.failed("wamid.2", "No entregado");
    verify(leads, times(1)).recordAdvisorNotice(lead, false, "No entregado");
  }
}
