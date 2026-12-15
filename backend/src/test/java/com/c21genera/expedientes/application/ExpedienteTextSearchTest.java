package com.c21genera.expedientes.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.c21genera.expedientes.AccreditationType;
import com.c21genera.expedientes.OperationType;
import com.c21genera.expedientes.PersonType;
import com.c21genera.expedientes.PropertyCaseType;
import com.c21genera.expedientes.PropertyLegalStatus;
import com.c21genera.expedientes.SignerCharacter;
import com.c21genera.expedientes.domain.Expediente;
import com.c21genera.expedientes.domain.ExpedienteParticipant;
import com.c21genera.expedientes.domain.ParticipantRole;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Control de Cambios #59: normalización y campos en los que coincide (la consulta SQL se prueba contra PostgreSQL). */
class ExpedienteTextSearchTest {

  private static Expediente laSalle() {
    return new Expediente(
        "EXP-2026-000044", "Dueña de prueba", PersonType.FISICA, SignerCharacter.PROPIETARIO, AccreditationType.ESCRITURA_PUBLICA, false,
        PropertyCaseType.HOUSING, OperationType.SALE, PropertyLegalStatus.values()[0], "Av. Río Mayo 10, Cuernavaca", "Casa Nueva Inglaterra La Salle",
        UUID.randomUUID(), UUID.randomUUID(), "Asesora Prueba");
  }

  @Test
  void ignoresCaseAccentsAndExtraSpaces() {
    assertThat(ExpedienteTextSearch.words("  LA   Sallé   la ")).containsExactly("la", "salle");
    assertThat(ExpedienteTextSearch.words("   ")).isEmpty();
    assertThat(ExpedienteTextSearch.words(null)).isEmpty();
    assertThat(ExpedienteTextSearch.normalize("Ñandú PEÑÓN")).isEqualTo("nandu penon");
  }

  @Test
  void saysWhichFieldMatched() {
    Expediente e = laSalle();
    for (String query : List.of("La Salle", "Salle", "nueva  INGLATERRA")) {
      assertThat(ExpedienteTextSearch.matchedFields(ExpedienteTextSearch.words(query), e, List.of(), null)).contains("Nombre de la propiedad");
    }
    assertThat(ExpedienteTextSearch.matchedFields(List.of("rio"), e, List.of(), null)).containsExactly("Domicilio");
    ExpedienteParticipant p = new ExpedienteParticipant(e.getId(), ParticipantRole.CO_OWNER, "José Peñón", 2);
    assertThat(ExpedienteTextSearch.matchedFields(List.of("penon"), e, List.of(p), null)).containsExactly("Persona relacionada");
    assertThat(ExpedienteTextSearch.matchedFields(List.of("inexistente"), e, List.of(p), null)).isEmpty();
  }
}
