package com.c21genera.assistant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.c21genera.assistant.application.TurnModels.TurnOutput;
import com.c21genera.assistant.domain.AssistantPolicy.Intent;
import com.c21genera.assistant.domain.Burst;
import com.c21genera.assistant.domain.Conversation;
import com.c21genera.assistant.domain.ConversationMessage;
import com.c21genera.assistant.infrastructure.ConversationRepository;
import com.c21genera.assistant.infrastructure.EscalationRepository;
import com.c21genera.assistant.infrastructure.MessageRepository;
import com.c21genera.assistant.infrastructure.TurnRepository;
import com.c21genera.assistant.infrastructure.WhatsAppCloudClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.c21genera.online21.PropertyCatalog.CatalogProperty;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** El bot contesta una sola vez a cada mensaje del cliente. */
class TurnProcessorTest {

  private static final Instant NOW = Instant.parse("2026-12-26T22:50:00Z");

  private final AssistantAgent agent = mock(AssistantAgent.class);
  private final List<ConversationMessage> stored = new ArrayList<>();
  private final UUID id = UUID.randomUUID();
  private Conversation conversation;
  private TurnProcessor processor;

  @BeforeEach
  void setUp() {
    conversation = new Conversation("5215500000000", "Cliente", false);
    ConversationRepository conversations = mock(ConversationRepository.class);
    when(conversations.lockById(any())).thenReturn(Optional.of(conversation));
    MessageRepository messages = mock(MessageRepository.class);
    when(messages.save(any())).thenAnswer(i -> {
      stored.add(i.getArgument(0));
      return i.getArgument(0);
    });
    when(messages.findRecent(any(), any())).thenAnswer(i -> stored.reversed());
    InboundService inbound = mock(InboundService.class);
    when(inbound.shouldRespond(any())).thenReturn(true);
    WhatsAppCloudClient whatsApp = mock(WhatsAppCloudClient.class);
    when(whatsApp.canSend()).thenReturn(true);
    when(agent.run(any()))
        .thenReturn(new TurnOutput("Respuesta", List.of(), "", Intent.BUY, List.of(), Map.of(), List.of(), "", false, true, null, List.of(), 1, 1, 0, "modelo"));
    processor =
        new TurnProcessor(
            conversations, messages, mock(TurnRepository.class), mock(EscalationRepository.class), inbound, agent,
            new ConversationJson(new ObjectMapper()), whatsApp, new TransactionTemplate(mock(PlatformTransactionManager.class)), Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void doesNotAnswerItself() {
    client("Hola, busco casa con alberca");
    processor.process(id);
    processor.process(id);
    processor.process(id);

    verify(agent, times(1)).run(any());
    assertThat(stored).filteredOn(m -> m.getRole() == ConversationMessage.Role.BOT).hasSize(1);
    assertThat(conversation.getProcessAfter()).isNull();
  }

  @Test
  void sendsEachOptionWithPhotoBetweenIntroAndQuestion() {
    CatalogProperty casa =
        new CatalogProperty(
            618971, null, null, "Casa en Tequesquitengo", "venta", "Casa", new BigDecimal("1850000"), "MXN", null, "Tequesquitengo", "Jojutla", "Morelos", 3, new BigDecimal("2.0"), null,
            null, null, null, null, "https://example.test/propiedad/618971", null, "https://example.test/a.webp", null);
    when(agent.run(any()))
        .thenReturn(
            new TurnOutput("Mira estas:", PropertyCard.of(List.of(casa, casa)), "¿Cuál te late?", Intent.BUY, List.of(), Map.of(), List.of(), "", false, true, null, List.of(), 1, 1, 0, "modelo"));
    client("Busco casa");
    processor.process(id);
    processor.process(id);

    List<ConversationMessage> sent = stored.stream().filter(m -> m.getRole() == ConversationMessage.Role.BOT).toList();
    assertThat(sent).hasSize(4);
    assertThat(sent.get(0).getText()).isEqualTo("Mira estas:");
    assertThat(sent.get(1).getPhotoUrl()).isEqualTo("https://example.test/a.webp");
    assertThat(sent.get(1).getText()).contains("Opción 1", "$1,850,000 MXN", "2 baños", "Núm. 618971").endsWith("https://example.test/propiedad/618971");
    assertThat(sent.get(2).getText()).contains("Opción 2");
    assertThat(sent.get(3).getText()).isEqualTo("¿Cuál te late?");
    verify(agent, times(1)).run(any());
  }

  @Test
  void answersTheNextClientMessage() {
    client("Hola");
    processor.process(id);
    client("¿Me mandas la liga?");
    processor.process(id);
    processor.process(id);

    verify(agent, times(2)).run(any());
  }

  @Test
  void conversationLeftPendingWithoutClientMessagesIsClosed() {
    client("Hola");
    processor.process(id);
    // Como quedaron las conversaciones atrapadas en el bucle: pendientes, pero solo con respuestas del bot.
    conversation.retryAt(NOW.minusSeconds(1));
    conversation.nextSeq(NOW);
    processor.process(id);

    verify(agent, times(1)).run(any());
    assertThat(conversation.getProcessAfter()).isNull();
  }

  private void client(String text) {
    Instant received = NOW.minusSeconds(60);
    long seq = conversation.nextSeq(received);
    stored.add(new ConversationMessage(id, seq, ConversationMessage.Role.CLIENT, text, null, ConversationMessage.Status.RECEIVED, received));
    conversation.inbound("Cliente", received, Burst.schedule(received, null, Duration.ofSeconds(5), Duration.ofSeconds(20)));
  }
}
