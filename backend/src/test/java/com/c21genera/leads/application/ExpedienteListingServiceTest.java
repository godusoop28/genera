package com.c21genera.leads.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** CC#54: el tipo de captación se toma de la publicación sin suponerlo. */
class ExpedienteListingServiceTest {

  @Test
  void readsCaptationTypeFromPublicationText() {
    assertThat(ExpedienteListingService.normalize("exclusiva")).isEqualTo("EXCLUSIVA");
    assertThat(ExpedienteListingService.normalize("Exclusiva")).isEqualTo("EXCLUSIVA");
    assertThat(ExpedienteListingService.normalize("opcion")).isEqualTo("OPCION");
    assertThat(ExpedienteListingService.normalize("En opción")).isEqualTo("OPCION");
  }

  @Test
  void unknownOrMissingCaptationStaysPending() {
    assertThat(ExpedienteListingService.normalize(null)).isNull();
    assertThat(ExpedienteListingService.normalize("  ")).isNull();
    assertThat(ExpedienteListingService.normalize("abierta")).isNull();
  }

  @Test
  void labelsForScreen() {
    assertThat(ExpedienteListingService.label("OPCION")).isEqualTo("En opción");
    assertThat(ExpedienteListingService.label("EXCLUSIVA")).isEqualTo("Exclusiva");
    assertThat(ExpedienteListingService.label(null)).isEqualTo("Sin dato");
  }
}
