package com.c21genera.expedientes.application;

import com.c21genera.expedientes.domain.Expediente;
import com.c21genera.expedientes.domain.ExpedienteParticipant;
import com.c21genera.expedientes.domain.ManualClientData;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import org.springframework.data.jpa.domain.Specification;

/**
 * Control de Cambios #59: qué campos busca el listado de expedientes y cómo compara.
 *
 * <p>Se busca por palabras: cada palabra escrita debe aparecer (completa o en parte) en alguno de
 * los campos, sin importar mayúsculas, acentos, espacios de más ni el orden. Así "La Salle",
 * "salle" y "casa  nueva inglaterra" encuentran "Casa Nueva Inglaterra La Salle". Se compara en la
 * base de datos contra los datos guardados: un expediente nuevo o recién editado aparece sin
 * recapturar nada.
 *
 * <p>Para buscar en un campo más basta agregarlo a una de las tres listas.
 */
final class ExpedienteTextSearch {

  private static final String ACCENTED = "áàäâãéèëêíìïîóòöôõúùüûñç";
  private static final String PLAIN = "aaaaaeeeeiiiiooooouuuunc";
  private static final int MAX_WORDS = 10;

  private record Field<T>(String label, String attribute, Function<T, String> getter) {}

  private static final List<Field<Expediente>> EXPEDIENTE_FIELDS =
      List.of(
          new Field<>("Nombre de la propiedad", "propertyReference", Expediente::getPropertyReference),
          new Field<>("Clave", "propertyKey", Expediente::getPropertyKey),
          new Field<>("Folio", "folio", Expediente::getFolio),
          new Field<>("Dueño", "ownerDisplayName", Expediente::getOwnerDisplayName),
          new Field<>("Domicilio", "propertyAddress", Expediente::getPropertyAddress),
          new Field<>("Asesor", "assignedAdvisorName", Expediente::getAssignedAdvisorName),
          new Field<>("Tipo de propiedad", "propertyCategoryName", e -> e.propertyClassification().categoryName()),
          new Field<>("Tipo de propiedad", "propertySubtypeName", e -> e.propertyClassification().subtypeName()),
          new Field<>("Tipo de propiedad", "propertyTypeDetail", e -> e.propertyClassification().detail()));

  private static final List<Field<ExpedienteParticipant>> PARTICIPANT_FIELDS =
      List.of(
          new Field<>("Persona relacionada", "fullName", ExpedienteParticipant::getFullName),
          new Field<>("RFC", "rfc", p -> p.details().rfc()),
          new Field<>("CURP", "curp", p -> p.details().curp()),
          new Field<>("Correo", "email", p -> p.details().email()),
          new Field<>("Teléfono", "phone", p -> p.details().phone()),
          new Field<>("Domicilio de una persona relacionada", "address", p -> p.details().address()));

  private static final List<Field<ManualClientData>> CLIENT_FIELDS =
      List.of(
          new Field<>("Correo", "email", ManualClientData::getEmail),
          new Field<>("Teléfono", "phone", ManualClientData::getPhone),
          new Field<>("Domicilio para notificaciones", "notificationAddress", ManualClientData::getNotificationAddress));

  private ExpedienteTextSearch() {}

  static String normalize(String value) {
    return value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).strip();
  }

  /** Palabras distintas de la búsqueda, ya normalizadas. */
  static List<String> words(String query) {
    return Arrays.stream(normalize(query).split("[\\s\\p{Z}]+")).filter(w -> !w.isEmpty()).distinct().limit(MAX_WORDS).toList();
  }

  static Specification<Expediente> matching(List<String> words) {
    return (root, query, cb) -> {
      List<jakarta.persistence.criteria.Predicate> all = new ArrayList<>();
      for (String word : words) {
        // "!" escapa los comodines que el usuario escriba ("%", "_").
        String like = "%" + word.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        List<jakarta.persistence.criteria.Predicate> any = new ArrayList<>(anyOf(root, EXPEDIENTE_FIELDS, like, cb));
        any.add(inRelated(ExpedienteParticipant.class, PARTICIPANT_FIELDS, root, query, like, cb));
        any.add(inRelated(ManualClientData.class, CLIENT_FIELDS, root, query, like, cb));
        all.add(cb.or(any.toArray(jakarta.persistence.criteria.Predicate[]::new)));
      }
      return cb.and(all.toArray(jakarta.persistence.criteria.Predicate[]::new));
    };
  }

  private static <T> jakarta.persistence.criteria.Predicate inRelated(
      Class<T> type, List<Field<T>> fields, Root<Expediente> root, jakarta.persistence.criteria.CriteriaQuery<?> query, String like, CriteriaBuilder cb) {
    Subquery<Integer> sub = query.subquery(Integer.class);
    Root<T> related = sub.from(type);
    return cb.exists(
        sub.select(cb.literal(1))
            .where(cb.equal(related.get("expedienteId"), root.get("id")), cb.or(anyOf(related, fields, like, cb).toArray(jakarta.persistence.criteria.Predicate[]::new))));
  }

  private static <T> List<jakarta.persistence.criteria.Predicate> anyOf(Root<T> root, List<Field<T>> fields, String like, CriteriaBuilder cb) {
    return fields.stream().map(f -> cb.like(plain(cb, root.<String>get(f.attribute())), like, '!')).toList();
  }

  /** Minúsculas y sin acentos, sin depender de la extensión unaccent de PostgreSQL. */
  private static Expression<String> plain(CriteriaBuilder cb, Expression<String> column) {
    return cb.function("translate", String.class, cb.lower(column), cb.literal(ACCENTED), cb.literal(PLAIN));
  }

  /** En qué campos coincidió un resultado, para explicarlo en la lista (sin repetir etiquetas). */
  static List<String> matchedFields(List<String> words, Expediente e, List<ExpedienteParticipant> participants, ManualClientData client) {
    Map<String, List<String>> values = new LinkedHashMap<>();
    collect(values, EXPEDIENTE_FIELDS, e);
    participants.forEach(p -> collect(values, PARTICIPANT_FIELDS, p));
    if (client != null) {
      collect(values, CLIENT_FIELDS, client);
    }
    // Si un solo campo trae todo lo buscado, ese lo explica; si no, los que aportaron alguna palabra.
    List<String> complete = labelsWhere(values, text -> words.stream().allMatch(text::contains));
    return complete.isEmpty() ? labelsWhere(values, text -> words.stream().anyMatch(text::contains)) : complete;
  }

  private static List<String> labelsWhere(Map<String, List<String>> values, Predicate<String> test) {
    return values.entrySet().stream().filter(v -> v.getValue().stream().anyMatch(test)).map(Map.Entry::getKey).toList();
  }

  private static <T> void collect(Map<String, List<String>> values, List<Field<T>> fields, T source) {
    for (Field<T> f : fields) {
      values.computeIfAbsent(f.label(), k -> new ArrayList<>()).add(normalize(f.getter().apply(source)));
    }
  }
}
