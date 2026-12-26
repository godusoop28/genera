package com.c21genera.online21.infrastructure;

import com.c21genera.online21.PropertyListings.PublishException;
import com.c21genera.online21.infrastructure.GenioKeys.Kind;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

/**
 * La nueva 21Online vista con la forma de la anterior, para que listado, ficha, bot y sincronización
 * funcionen igual. La oficina cabe en una o dos páginas: se lee completa y se guarda un minuto en memoria
 * (la API permite 120 llamadas por minuto).
 */
@Component
class GenioPlatform {

  private static final Logger log = LoggerFactory.getLogger(GenioPlatform.class);
  private static final Duration FRESH = Duration.ofMinutes(1);
  private static final String UUID_KEY = "[0-9a-fA-F-]{36}";
  private static final int PAGE = 30;
  /** Desde aquí numera online21_key_seq (V064): una clave numérica en ese rango chocaría con otra propiedad. */
  private static final long FIRST_OWN_ID = Online21PropertyMapper.FIRST_OWN_ID;

  private final GenioApi api;
  private final GenioKeys keys;
  private final Online21Properties properties;
  private final ObjectMapper objectMapper;
  private final Clock clock;
  private Office office;
  private Instant loadedAt = Instant.EPOCH;

  private record Property(ObjectNode node, String listingKey, String resourceKey) {}

  private record Office(Map<Long, Property> properties, Map<Long, JsonNode> users, List<JsonNode> activeUsers) {}

  GenioPlatform(GenioApi api, GenioKeys keys, Online21Properties properties, ObjectMapper objectMapper, Clock clock) {
    this.api = api;
    this.keys = keys;
    this.properties = properties;
    this.objectMapper = objectMapper;
    this.clock = clock;
  }

  boolean configured() {
    return api.configured();
  }

  private synchronized Office office() {
    if (office != null && clock.instant().isBefore(loadedAt.plus(FRESH))) {
      return office;
    }
    Map<Long, JsonNode> users = new LinkedHashMap<>();
    Map<String, Long> memberIds = new HashMap<>();
    List<JsonNode> active = new ArrayList<>();
    for (JsonNode m : api.all("Member", "")) {
      String key = m.path("MemberKey").asText();
      long id = keys.idOf(Kind.MEMBER, key, java.util.Arrays.asList(m.path("MemberEmail").asText(null), m.path("MemberAccountEmail").asText(null)));
      memberIds.put(key, id);
      JsonNode user = GenioMapper.toUser(m, id);
      users.put(id, user);
      if (!"Inactive".equals(m.path("MemberStatus").asText())) {
        active.add(user);
      }
    }
    Map<Long, Property> listings = new LinkedHashMap<>();
    api.all("Property", "").stream()
        .sorted(Comparator.comparing((JsonNode p) -> p.path("ModificationTimestamp").asText("")).reversed())
        .forEach(
            p -> {
              String listingKey = p.path("ListingKey").asText();
              String resourceKey = GenioMapper.resourceKey(p);
              long id = propertyId(listingKey, resourceKey);
              Long advisor = p.hasNonNull("ListAgentKey") ? memberIds.get(p.get("ListAgentKey").asText()) : null;
              listings.put(id, new Property(GenioMapper.toProperty(p, id, advisor, properties.officeNumber()), listingKey, resourceKey));
            });
    office = new Office(listings, users, active);
    loadedAt = clock.instant();
    return office;
  }

  private synchronized void forget() {
    loadedAt = Instant.EPOCH;
  }

  /** Las que vienen de la plataforma anterior conservan su número; a las nuevas se les asigna uno. */
  private long propertyId(String listingKey, String resourceKey) {
    if (listingKey.matches("\\d{1,18}") && Long.parseLong(listingKey) < FIRST_OWN_ID) {
      return Long.parseLong(listingKey);
    }
    return keys.idOfProperty(listingKey, resourceKey);
  }

  // ---------------------------------------------------------------------------
  // Lectura
  // ---------------------------------------------------------------------------

  JsonNode property(long id) {
    Property p = office().properties().get(id);
    return p == null ? null : p.node();
  }

  List<JsonNode> promoted() {
    return office().properties().values().stream().map(Property::node).filter(n -> "enPromocion".equals(n.path("status").asText())).map(JsonNode.class::cast).toList();
  }

  JsonNode page(Map<String, String> filters, int page) {
    List<JsonNode> found =
        office().properties().values().stream().map(Property::node).filter(n -> filters.entrySet().stream().allMatch(f -> matches(n, f.getKey(), f.getValue()))).map(JsonNode.class::cast).toList();
    return envelope(found, page);
  }

  private static boolean matches(JsonNode n, String filter, String value) {
    return switch (filter) {
      case "match_ubicacion" -> {
        String text =
            plain(String.join(" ", n.path("colonia").asText(""), n.path("municipio").asText(""), n.path("estado").asText(""), n.path("direccionCompleta").asText(""), n.path("clave").asText("")));
        yield java.util.Arrays.stream(plain(value).split("\\s+")).allMatch(text::contains);
      }
      case "municipio" -> plain(n.path("municipio").asText("")).contains(plain(value));
      default -> value.equals(n.path(filter).asText());
    };
  }

  private static String plain(String s) {
    return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).trim();
  }

  JsonNode byIds(List<Long> ids) {
    return envelope(ids.stream().map(this::property).filter(Objects::nonNull).toList(), 1);
  }

  JsonNode users(int page) {
    return envelope(office().activeUsers(), page);
  }

  JsonNode user(long id) {
    return office().users().get(id);
  }

  /** Prospectos de 21Online interesados en una propiedad (la API no filtra por propiedad). */
  JsonNode prospects(long propertyId, int page) {
    Property p = office().properties().get(propertyId);
    String listingKey = p != null ? p.listingKey() : Long.toString(propertyId);
    String resourceKey = p == null ? null : p.resourceKey();
    List<JsonNode> found =
        api.all("Lead", "").stream()
            .filter(l -> l.hasNonNull("InterestListingKey"))
            .filter(l -> l.get("InterestListingKey").asText().equals(listingKey) || l.get("InterestListingKey").asText().equals(resourceKey))
            .map(l -> (JsonNode) GenioMapper.toProspect(l))
            .toList();
    // Todos juntos: paginar aquí repetiría la descarga completa por cada página.
    ObjectNode root = JsonNodeFactory.instance.objectNode();
    ArrayNode members = root.putArray("hydra:member");
    if (page == 1) {
      found.forEach(members::add);
    }
    return root;
  }

  private static ObjectNode envelope(List<JsonNode> all, int page) {
    ObjectNode root = JsonNodeFactory.instance.objectNode();
    ArrayNode members = root.putArray("hydra:member");
    int from = Math.min(all.size(), (page - 1) * PAGE);
    int to = Math.min(all.size(), from + PAGE);
    all.subList(from, to).forEach(members::add);
    root.put("hydra:totalItems", all.size());
    ObjectNode view = root.putObject("hydra:view");
    if (to < all.size()) {
      view.put("hydra:next", Integer.toString(page + 1));
    }
    return root;
  }

  // ---------------------------------------------------------------------------
  // Escritura
  // ---------------------------------------------------------------------------

  long create(Map<String, Object> payload) {
    Map<String, Object> body = GenioMapper.toReso(payload, Map.of(), agentKey(payload));
    if (payload.get("idIntegrador") != null) {
      // Upsert de 21Online: un reintento actualiza la misma propiedad en vez de duplicarla.
      body.put("ExternalId", payload.get("idIntegrador"));
    }
    JsonNode created = api.post("Property", body);
    forget();
    if (created == null || !created.hasNonNull("ListingKey")) {
      throw new IllegalStateException("21Online no devolvió la clave de la propiedad");
    }
    String key = created.get("ListingKey").asText();
    return propertyId(key, null);
  }

  void update(long id, Map<String, Object> changes) {
    Property p = office().properties().get(id);
    Map<String, Object> current = p == null ? Map.of() : objectMapper.convertValue(p.node(), new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {});
    Map<String, Object> body = GenioMapper.toReso(changes, current, agentKey(changes));
    if (body.isEmpty()) {
      return;
    }
    // Recién dada de alta: no aparece en el inventario hasta que 21Online la aprueba.
    Set<String> candidates = new LinkedHashSet<>();
    if (p != null && p.resourceKey() != null) {
      candidates.add(p.resourceKey());
    }
    // La API edita por la clave interna (UUID); la "GI-…" o el número quedan como último recurso.
    keys.keysOf(Kind.PROPERTY, id).stream().sorted(Comparator.comparing((String k) -> !k.matches(UUID_KEY))).forEach(candidates::add);
    if (p != null) {
      candidates.add(p.listingKey());
    }
    if (candidates.isEmpty()) {
      throw new PublishException("La propiedad ya no está activa en 21Online: edítala o reactívala directamente allá.", false);
    }
    for (String key : candidates) {
      try {
        api.patch("Property/" + key, body);
        forget();
        return;
      } catch (RestClientResponseException e) {
        if (e.getStatusCode().value() != 404) {
          throw e;
        }
      }
    }
    throw new PublishException("21Online no encontró la propiedad para editarla (puede no tener fotos o ya no estar activa). El cambio quedó guardado en Genera; hazlo también en 21Online.", false);
  }

  private String agentKey(Map<String, Object> payload) {
    Object iri = payload.get("usuarios");
    return iri == null ? null : keys.keyOf(Kind.MEMBER, Long.parseLong(iri.toString().replaceAll(".*/", "")));
  }

  /**
   * Prospecto nuevo (o el que ya existía con ese teléfono o correo). La API no recibe propiedad ni mensaje:
   * van en una nota. El asesor lo asigna 21Online con las reglas de la oficina.
   */
  Long createProspect(Map<String, Object> payload) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("name", payload.get("nombre"));
    if (payload.get("telefono") != null) {
      body.put("phone", payload.get("telefono"));
    }
    if (payload.get("email") != null) {
      body.put("email", payload.get("email"));
    }
    JsonNode created = api.post("Lead", body);
    String key = created == null ? null : created.hasNonNull("LeadKey") ? created.get("LeadKey").asText() : created.hasNonNull("id") ? created.get("id").asText() : null;
    if (key == null) {
      return null;
    }
    String text = Objects.toString(payload.get("mensaje"), "").trim();
    if (payload.get("idPropiedades") != null) {
      text = "Propiedad " + payload.get("idPropiedades") + ". " + text;
    }
    if (!text.isEmpty()) {
      try {
        api.post("Lead/" + key + "/notes", Map.of("text", text.length() > 500 ? text.substring(0, 499) + "…" : text));
      } catch (RuntimeException e) {
        // El prospecto ya quedó registrado; sin la nota solo falta el contexto.
        log.warn("No se pudo agregar la nota al prospecto en 21Online ({})", e instanceof RestClientResponseException r ? "HTTP " + r.getStatusCode().value() : e.getClass().getSimpleName());
      }
    }
    return keys.idOf(Kind.LEAD, key);
  }
}
