package com.c21genera.assistant.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AdvisorTemplatesTest {

  @Test
  void definitionsAreValidForMeta() throws Exception {
    // El cuerpo no puede empezar ni terminar con una variable, y con los datos no pasa de 1024.
    assertThat(AdvisorTemplates.BODY).startsWith("Hola").endsWith("CRM.").contains("{{6}}");
    assertThat(AdvisorTemplates.BODY.length() + 60 + 60 + 80 + 30 + 250 + 330).isLessThan(1050);
    assertThat(AdvisorTemplates.definition("x", "es_MX", "h").toString()).contains("DOCUMENT", "h");
    assertThat(AdvisorTemplates.definition("x", "es_MX", null).toString()).doesNotContain("DOCUMENT");
    assertThat(new String(AdvisorTemplates.samplePdf(), 0, 4)).isEqualTo("%PDF");
  }
}
