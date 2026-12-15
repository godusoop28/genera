package com.c21genera.consultations.application;

import com.c21genera.consultations.domain.ConsultationMessage;
import com.c21genera.consultations.domain.ConsultationMessage.Role;
import com.c21genera.consultations.domain.ConsultationMessage.Status;
import com.c21genera.consultations.infrastructure.ConsultationMessageRepository;
import com.c21genera.documents.DocumentsApi;
import com.c21genera.documents.DocumentsApi.CurrentDocumentView;
import com.c21genera.documents.DocumentsApi.VersionView;
import com.c21genera.shared.ai.OpenAiBackgroundClient;
import com.c21genera.shared.ai.OpenAiBackgroundClient.ResponseState;
import com.c21genera.shared.config.CoreConfig;
import com.c21genera.shared.domain.ConflictException;
import com.c21genera.shared.domain.UnprocessableException;
import com.c21genera.shared.events.Actor;
import com.c21genera.shared.events.DocumentEvents.DocumentsConsultedWithAi;
import com.c21genera.shared.storage.FileStorage;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Control de Cambios #57: un directivo selecciona documentos de un expediente y le pregunta a la IA.
 *
 * <p>Solo corre cuando alguien envía una pregunta; nunca al cargar o revisar. Es de solo lectura:
 * no tiene cómo modificar documentos, datos ni revisiones. Cada persona ve únicamente su propia
 * conversación. Los PDF se suben al proveedor de IA para esa respuesta y se borran (junto con la
 * respuesta guardada allá) en cuanto termina.
 */
@Service
public class ConsultationService {

  private static final Logger log = LoggerFactory.getLogger(ConsultationService.class);

  public static final int MAX_DOCUMENTS = 8;
  static final int MAX_QUESTION = 4000;
  /** Tope del proveedor por petición: 50 MB entre todos los archivos. */
  static final long MAX_TOTAL_BYTES = 45L * 1024 * 1024;
  /** Mensajes anteriores que se mandan como contexto de las preguntas de seguimiento. */
  static final int HISTORY = 12;
  private static final Duration TIMEOUT = Duration.ofMinutes(15);

  private final ConsultationMessageRepository repository;
  private final DocumentsApi documents;
  private final FileStorage fileStorage;
  private final OpenAiBackgroundClient ai;
  private final String reasoningEffort;
  private final ApplicationEventPublisher events;
  private final Clock clock;
  private final Executor executor;
  private final TransactionOperations transaction;

  @Autowired
  public ConsultationService(
      ConsultationMessageRepository repository,
      DocumentsApi documents,
      FileStorage fileStorage,
      OpenAiBackgroundClient ai,
      @Value("${app.consultations.reasoning-effort:low}") String reasoningEffort,
      ApplicationEventPublisher events,
      Clock clock,
      PlatformTransactionManager transactionManager) {
    // Un solo hilo: subir a la vez varios PDF de decenas de MB no cabe en la memoria del servidor.
    this(
        repository, documents, fileStorage, ai, reasoningEffort, events, clock,
        Executors.newSingleThreadExecutor(CoreConfig.backgroundThreads("ai-consulta-")), new TransactionTemplate(transactionManager));
  }

  ConsultationService(
      ConsultationMessageRepository repository,
      DocumentsApi documents,
      FileStorage fileStorage,
      OpenAiBackgroundClient ai,
      String reasoningEffort,
      ApplicationEventPublisher events,
      Clock clock,
      Executor executor,
      TransactionOperations transaction) {
    this.repository = repository;
    this.documents = documents;
    this.fileStorage = fileStorage;
    this.ai = ai;
    this.reasoningEffort = reasoningEffort;
    this.events = events;
    this.clock = clock;
    this.executor = executor;
    this.transaction = transaction;
  }

  @PreDestroy
  void shutdown() {
    if (executor instanceof ExecutorService service) {
      service.shutdownNow();
    }
  }

  public boolean available() {
    return ai.configured() && ai.defaultModel() != null && !ai.defaultModel().isBlank();
  }

  /** ready: ya terminó de procesarse y se puede consultar. */
  public record SelectableDocument(UUID id, String name, boolean ready) {}

  public List<SelectableDocument> selectable(UUID expedienteId) {
    return documents.currentDocumentsOf(expedienteId).stream()
        .map(d -> new SelectableDocument(d.documentId(), d.name(), d.pdfStorageKey() != null))
        .toList();
  }

  /** La conversación propia; antes completa la respuesta que la IA ya terminó. */
  public List<ConsultationMessage> messages(UUID expedienteId, UUID userId) {
    List<ConsultationMessage> list = repository.findByExpedienteIdAndUserIdOrderByCreatedAtAsc(expedienteId, userId);
    list.stream().filter(ConsultationMessage::isOpen).forEach(this::refresh);
    return list;
  }

  private record Selected(String name, String label, String pdfStorageKey) {}

  public void ask(UUID expedienteId, String question, List<UUID> documentIds, Actor actor) {
    String text = question == null ? "" : question.strip();
    if (text.isEmpty()) {
      throw new UnprocessableException("QUESTION_REQUIRED", "Escribe tu pregunta.");
    }
    if (text.length() > MAX_QUESTION) {
      throw new UnprocessableException("QUESTION_TOO_LONG", "La pregunta puede tener hasta " + MAX_QUESTION + " caracteres.");
    }
    if (!available()) {
      throw new UnprocessableException("AI_NOT_CONFIGURED", "La inteligencia artificial no está configurada en el servidor.");
    }
    List<Selected> selected = select(expedienteId, documentIds);
    List<ConsultationMessage> history = messages(expedienteId, actor.userId());
    if (history.stream().anyMatch(ConsultationMessage::isOpen)) {
      throw new ConflictException("ANSWER_PENDING", "La IA todavía está respondiendo la pregunta anterior; espera un momento.");
    }
    List<String> labels = selected.stream().map(Selected::label).toList();
    Instant now = clock.instant();
    // En transacción: los eventos de la bitácora solo se entregan al confirmar.
    ConsultationMessage answer =
        transaction.execute(
            tx -> {
              repository.save(ConsultationMessage.question(expedienteId, actor.userId(), text, labels, now));
              // En la bitácora queda qué documentos se consultaron, no la pregunta.
              events.publishEvent(new DocumentsConsultedWithAi(expedienteId, labels, actor));
              return repository.save(ConsultationMessage.queuedAnswer(expedienteId, actor.userId(), labels, now.plusMillis(1)));
            });
    executor.execute(() -> submit(answer, selected, history, text));
  }

  /** Solo documentos vigentes de ESTE expediente (al que ya se verificó el acceso). */
  private List<Selected> select(UUID expedienteId, List<UUID> documentIds) {
    LinkedHashSet<UUID> ids = new LinkedHashSet<>(documentIds == null ? List.of() : documentIds);
    if (ids.isEmpty()) {
      throw new UnprocessableException("DOCUMENTS_REQUIRED", "Selecciona al menos un documento para consultar.");
    }
    if (ids.size() > MAX_DOCUMENTS) {
      throw new UnprocessableException("TOO_MANY_DOCUMENTS", "Puedes consultar hasta " + MAX_DOCUMENTS + " documentos a la vez.");
    }
    Map<UUID, CurrentDocumentView> current = new LinkedHashMap<>();
    documents.currentDocumentsOf(expedienteId).forEach(d -> current.put(d.documentId(), d));
    List<Selected> selected = new ArrayList<>();
    for (UUID id : ids) {
      CurrentDocumentView d = current.get(id);
      if (d == null) {
        throw new UnprocessableException("DOCUMENT_NOT_AVAILABLE", "Uno de los documentos ya no está disponible en este expediente; vuelve a seleccionarlos.");
      }
      if (d.pdfStorageKey() == null) {
        throw new UnprocessableException("DOCUMENT_PROCESSING", "«" + d.name() + "» todavía se está procesando; inténtalo en unos minutos.");
      }
      String version = documents.versionViewsOf(id).stream().findFirst().map(VersionView::versionNumber).map(n -> " (versión " + n + ")").orElse("");
      selected.add(new Selected(d.name(), d.name() + version, d.pdfStorageKey()));
    }
    return selected;
  }

  private void submit(ConsultationMessage answer, List<Selected> selected, List<ConsultationMessage> history, String question) {
    List<String> fileIds = new ArrayList<>();
    try {
      List<Object> content = new ArrayList<>();
      long total = 0;
      for (int i = 0; i < selected.size(); i++) {
        Selected d = selected.get(i);
        byte[] pdf = read(d.pdfStorageKey(), MAX_TOTAL_BYTES - total);
        if (pdf == null) {
          throw new UnprocessableException(
              "DOCUMENTS_TOO_LARGE",
              "Los documentos seleccionados pesan más de " + MAX_TOTAL_BYTES / (1024 * 1024) + " MB en total. Selecciona menos documentos.");
        }
        total += pdf.length;
        fileIds.add(ai.uploadFile("documento-" + (i + 1) + ".pdf", pdf, "application/pdf"));
        answer.filesUploaded(fileIds);
        repository.save(answer);
        content.add(Map.of("type", "input_text", "text", "Documento " + (i + 1) + ": " + d.label()));
        content.add(Map.of("type", "input_file", "file_id", fileIds.getLast()));
      }
      content.add(Map.of("type", "input_text", "text", "PREGUNTA DEL DIRECTIVO:\n" + question));
      answer.submitted(ai.createInBackground(request(history, content)));
      if (!repository.existsById(answer.getId())) {
        // Borró la conversación mientras se subían los archivos.
        releaseAiCopies(answer);
        return;
      }
      repository.save(answer);
    } catch (UnprocessableException e) {
      fail(answer, e.getMessage());
    } catch (RuntimeException e) {
      log.warn("Consulta con IA {}: no se pudo enviar: {}", answer.getId(), e.getMessage());
      fail(answer, "No se pudieron enviar los documentos a la IA. Inténtalo de nuevo.");
    }
  }

  private Map<String, Object> request(List<ConsultationMessage> history, List<Object> content) {
    List<Object> items = new ArrayList<>();
    List<ConsultationMessage> done = history.stream().filter(m -> m.getStatus() == Status.DONE && m.getContent() != null).toList();
    for (ConsultationMessage m : done.subList(Math.max(0, done.size() - HISTORY), done.size())) {
      boolean user = m.getRole() == Role.USER;
      String text = user ? "(Documentos seleccionados entonces: " + String.join(", ", m.documentList()) + ")\n" + m.getContent() : m.getContent();
      items.add(Map.of("role", user ? "user" : "assistant", "content", text));
    }
    items.add(Map.of("role", "user", "content", content));
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", ai.defaultModel());
    body.put("instructions", ConsultationPrompt.INSTRUCTIONS);
    body.put("input", items);
    body.put("max_output_tokens", 16_000);
    if (reasoningEffort != null && !reasoningEffort.isBlank()) {
      body.put("reasoning", Map.of("effort", reasoningEffort));
    }
    return body;
  }

  /** Respuestas que nadie está viendo: se completan igual para borrar cuanto antes las copias en el proveedor. */
  @Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT45S")
  void refreshOpen() {
    repository.findByStatusIn(List.of(Status.QUEUED, Status.PENDING)).forEach(this::refresh);
  }

  private void refresh(ConsultationMessage m) {
    try {
      if (Duration.between(m.getCreatedAt(), clock.instant()).compareTo(TIMEOUT) > 0) {
        // También cubre un reinicio del servidor a media subida.
        if (m.getAiResponseId() != null) {
          ai.cancel(m.getAiResponseId());
        }
        fail(m, "La IA tardó demasiado en responder; vuelve a preguntar.");
        return;
      }
      if (m.getStatus() != Status.PENDING) {
        return;
      }
      ResponseState state = ai.get(m.getAiResponseId());
      if (!state.finished()) {
        return;
      }
      if (state.completed() && !state.text().isBlank()) {
        m.answered(state.text(), clock.instant());
        releaseAiCopies(m);
        saveIfPresent(m);
      } else {
        log.warn("Consulta con IA {}: terminó en {}: {}", m.getId(), state.status(), state.error());
        fail(m, "La IA no pudo responder con estos documentos. Prueba con menos documentos o cambia la pregunta.");
      }
    } catch (OpenAiBackgroundClient.AiException e) {
      log.warn("Consulta con IA {}: error temporal: {}", m.getId(), e.getMessage());
    }
  }

  private void fail(ConsultationMessage m, String reason) {
    m.failed(reason, clock.instant());
    releaseAiCopies(m);
    saveIfPresent(m);
  }

  /** Sin esto, guardar una respuesta tardía reviviría una conversación que la persona ya borró. */
  private void saveIfPresent(ConsultationMessage m) {
    if (repository.existsById(m.getId())) {
      repository.save(m);
    }
  }

  private void releaseAiCopies(ConsultationMessage m) {
    m.fileIds().forEach(ai::deleteFile);
    if (m.getAiResponseId() != null) {
      ai.deleteResponse(m.getAiResponseId());
    }
    m.aiCopiesDeleted();
  }

  public void clear(UUID expedienteId, UUID userId) {
    List<ConsultationMessage> list = repository.findByExpedienteIdAndUserIdOrderByCreatedAtAsc(expedienteId, userId);
    for (ConsultationMessage m : list) {
      if (m.isOpen() && m.getAiResponseId() != null) {
        ai.cancel(m.getAiResponseId());
      }
      releaseAiCopies(m);
    }
    repository.deleteAll(list);
  }

  private byte[] read(String key, long max) {
    try (InputStream in = fileStorage.get(key)) {
      byte[] bytes = in.readNBytes((int) max + 1);
      return bytes.length > max ? null : bytes;
    } catch (IOException e) {
      throw new IllegalStateException("No se pudo leer el documento", e);
    }
  }
}
