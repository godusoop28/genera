package com.c21genera.documents.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.c21genera.documents.domain.DocumentPrintRequest.Status;
import com.c21genera.shared.domain.ConflictException;
import com.c21genera.shared.events.Actor;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Control de Cambios #55. */
class DocumentPrintRequestTest {

  private final Actor advisor = Actor.staff(UUID.randomUUID(), "Asesor", "ADVISOR");
  private final Actor director = Actor.staff(UUID.randomUUID(), "Directora", "DIRECTOR");

  @Test
  void someoneElseDecidesAndOnlyOnce() {
    DocumentPrintRequest request = new DocumentPrintRequest(mock(Document.class), UUID.randomUUID(), "Notaría", advisor, Instant.now());
    assertThatThrownBy(() -> request.decide(true, null, advisor, Instant.now())).isInstanceOf(ConflictException.class);
    request.decide(true, null, director, Instant.now());
    assertThat(request.getStatus()).isEqualTo(Status.AUTHORIZED);
    assertThatThrownBy(() -> request.decide(false, null, director, Instant.now())).isInstanceOf(ConflictException.class);
  }
}
