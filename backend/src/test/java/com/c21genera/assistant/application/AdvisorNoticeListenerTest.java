package com.c21genera.assistant.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.c21genera.assistant.domain.Conversation;
import com.c21genera.assistant.infrastructure.ConversationRepository;
import com.c21genera.assistant.infrastructure.WhatsAppCloudClient;
import com.c21genera.assistant.infrastructure.WhatsAppCloudClient.SendResult;
import com.c21genera.leads.LeadIntake;
import com.c21genera.online21.PropertyCatalog;
import com.c21genera.online21.PropertyDossier;
import com.c21genera.shared.events.LeadEvents.LeadAssigned;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AdvisorNoticeListenerTest {

  private static final Instant NOW = Instant.parse("2026-12-26T23:30:00Z");
  private static final SendResult OK = new SendResult(true, "id", null, false, false);
  private static final SendResult NOT_APPROVED = new SendResult(false, null, "WhatsApp 404: plantilla sin aprobar", false, false);
  private static final String TO = "527770000000";

  private final WhatsAppCloudClient whatsApp = mock(WhatsAppCloudClient.class);
  private final LeadIntake leads = mock(LeadIntake.class);
  private final PropertyDossier dossier = mock(PropertyDossier.class);
  private final PropertyCatalog catalog = mock(PropertyCatalog.class);
  private final ConversationRepository conversations = mock(ConversationRepository.class);
  private final AdvisorNoticeListener listener = new AdvisorNoticeListener(whatsApp, leads, dossier, catalog, conversations, mock(DeliveryFailures.class), Clock.fixed(NOW, ZoneOffset.UTC));
  private final LeadAssigned event = new LeadAssigned(UUID.randomUUID(), UUID.randomUUID(), "Ana", "+52 777 000 0000", "aviso", 618971L, List.of("Ana"));

  @BeforeEach
  void setUp() {
    when(whatsApp.canSend()).thenReturn(true);
    when(whatsApp.uploadPdf(any())).thenReturn("media");
    when(whatsApp.sendText(anyString(), anyString())).thenReturn(OK);
    when(catalog.cached(anyLong())).thenReturn(Optional.empty());
    when(dossier.sheet(anyLong(), any())).thenReturn(Optional.of(new byte[] {1}));
  }

  @Test
  void approvedTemplateCarriesTheSheet() {
    when(whatsApp.sendAdvisorTemplate(eq(TO), any(), eq("media"), eq("Ficha-618971.pdf"))).thenReturn(OK);
    listener.on(event);
    verify(whatsApp, never()).sendText(anyString(), anyString());
    verify(leads).recordAdvisorNotice(event.leadId(), true, null);
  }

  @Test
  void withoutSheetTheNoticeStillGoesOut() {
    when(dossier.sheet(anyLong(), any())).thenThrow(new IllegalStateException());
    when(whatsApp.sendAdvisorTemplate(eq(TO), any(), isNull(), isNull())).thenReturn(OK);
    listener.on(event);
    verify(leads).recordAdvisorNotice(event.leadId(), true, null);
  }

  @Test
  void beforeApprovalItOnlyWritesToAdvisorsWhoWroteRecently() {
    when(whatsApp.sendAdvisorTemplate(any(), any(), any(), any())).thenReturn(NOT_APPROVED);
    listener.on(event);
    verify(whatsApp, never()).sendText(anyString(), anyString());
    verify(leads).recordAdvisorNotice(eq(event.leadId()), eq(false), contains("24 h"));

    Conversation c = mock(Conversation.class);
    when(c.getLastInboundAt()).thenReturn(NOW.minusSeconds(600));
    when(conversations.findByWaIdIn(any())).thenReturn(List.of(c));
    listener.on(event);
    verify(whatsApp).sendText(TO, "aviso");
    verify(whatsApp).sendDocument(TO, "media", "Ficha-618971.pdf");
    verify(leads).recordAdvisorNotice(event.leadId(), true, null);
  }
}
