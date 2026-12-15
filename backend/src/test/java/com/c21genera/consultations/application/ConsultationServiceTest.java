package com.c21genera.consultations.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.c21genera.consultations.domain.ConsultationMessage;
import com.c21genera.consultations.domain.ConsultationMessage.Role;
import com.c21genera.consultations.domain.ConsultationMessage.Status;
import com.c21genera.consultations.infrastructure.ConsultationMessageRepository;
import com.c21genera.documents.DocumentsApi;
import com.c21genera.documents.DocumentsApi.CurrentDocumentView;
import com.c21genera.shared.ai.OpenAiBackgroundClient;
import com.c21genera.shared.ai.OpenAiBackgroundClient.ResponseState;
import com.c21genera.shared.domain.ConflictException;
import com.c21genera.shared.domain.UnprocessableException;
import com.c21genera.shared.events.Actor;
import com.c21genera.shared.storage.FileStorage;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionOperations;

/** Control de Cambios #57. */
class ConsultationServiceTest {

  private final UUID expediente = UUID.randomUUID();
  private final UUID deed = UUID.randomUUID();
  private final Actor director = Actor.staff(UUID.randomUUID(), "Directora", "DIRECTOR");
  private final List<ConsultationMessage> store = new ArrayList<>();
  private final List<Object> events = new ArrayList<>();
  private final OpenAiBackgroundClient ai = mock(OpenAiBackgroundClient.class);
  private ConsultationService service;

  @BeforeEach
  void setUp() {
    ConsultationMessageRepository repository = mock(ConsultationMessageRepository.class);
    when(repository.save(any()))
        .thenAnswer(
            inv -> {
              if (!store.contains(inv.<ConsultationMessage>getArgument(0))) {
                store.add(inv.getArgument(0));
              }
              return inv.getArgument(0);
            });
    when(repository.existsById(any())).thenAnswer(inv -> store.stream().anyMatch(m -> m.getId().equals(inv.getArgument(0))));
    when(repository.findByExpedienteIdAndUserIdOrderByCreatedAtAsc(expediente, director.userId())).thenAnswer(inv -> List.copyOf(store));
    org.mockito.Mockito.doAnswer(
            inv -> {
              store.removeAll((Collection<?>) inv.getArgument(0));
              return null;
            })
        .when(repository)
        .deleteAll(any());
    DocumentsApi documents = mock(DocumentsApi.class);
    when(documents.currentDocumentsOf(expediente)).thenReturn(List.of(new CurrentDocumentView(deed, "DEED", "Escritura", "ACCEPTED", "k.pdf")));
    FileStorage storage = mock(FileStorage.class);
    when(storage.get("k.pdf")).thenAnswer(inv -> new ByteArrayInputStream(new byte[10]));
    when(ai.configured()).thenReturn(true);
    when(ai.defaultModel()).thenReturn("gpt-test");
    when(ai.uploadFile(any(), any(), any())).thenReturn("file-1");
    when(ai.createInBackground(any())).thenReturn("resp-1");
    when(ai.get("resp-1")).thenReturn(new ResponseState("in_progress", "", List.of(), null));
    service =
        new ConsultationService(
            repository, documents, storage, ai, "low", events::add, Clock.fixed(Instant.parse("2026-12-14T18:00:00Z"), ZoneOffset.UTC), Runnable::run,
            TransactionOperations.withoutTransaction());
  }

  @Test
  void answersWithTheSelectedDocumentsAndDeletesTheCopiesAtTheProvider() {
    service.ask(expediente, "¿Quién es el propietario?", List.of(deed), director);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> request = ArgumentCaptor.forClass(Map.class);
    verify(ai).createInBackground(request.capture());
    assertThat(request.getValue()).doesNotContainKey("tools");
    assertThat(request.getValue().get("input").toString()).contains("Documento 1: Escritura", "file-1", "¿Quién es el propietario?");
    assertThat(events).singleElement().satisfies(e -> assertThat(e.toString()).contains("Escritura").doesNotContain("propietario"));
    assertThatThrownBy(() -> service.ask(expediente, "Otra", List.of(deed), director)).isInstanceOf(ConflictException.class);

    when(ai.get("resp-1")).thenReturn(new ResponseState("completed", "Juan (Escritura, pág. 2)", List.of(), null));
    List<ConsultationMessage> messages = service.messages(expediente, director.userId());
    assertThat(messages.getLast().getRole()).isEqualTo(Role.ASSISTANT);
    assertThat(messages.getLast().getStatus()).isEqualTo(Status.DONE);
    verify(ai).deleteFile("file-1");
    verify(ai).deleteResponse("resp-1");
  }

  @Test
  void onlyDocumentsOfThisExpedienteCanBeConsulted() {
    assertThatThrownBy(() -> service.ask(expediente, "¿?", List.of(UUID.randomUUID()), director)).isInstanceOf(UnprocessableException.class);
    assertThatThrownBy(() -> service.ask(expediente, "¿?", List.of(), director)).isInstanceOf(UnprocessableException.class);
    verify(ai, never()).uploadFile(any(), any(), any());
    assertThat(store).isEmpty();
  }

  @Test
  void aFailureIsReportedAndCopiesAreReleased() {
    when(ai.createInBackground(any())).thenThrow(new IllegalStateException("boom"));
    service.ask(expediente, "¿?", List.of(deed), director);
    assertThat(store.getLast().getStatus()).isEqualTo(Status.FAILED);
    verify(ai).deleteFile("file-1");
  }

  @Test
  void clearingCancelsAndDeletes() {
    service.ask(expediente, "¿?", List.of(deed), director);
    service.clear(expediente, director.userId());
    verify(ai).cancel("resp-1");
    verify(ai).deleteResponse("resp-1");
    assertThat(store).isEmpty();
  }
}
