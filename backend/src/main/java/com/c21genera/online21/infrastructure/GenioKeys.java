package com.c21genera.online21.infrastructure;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Claves de la nueva 21Online ↔ número con el que Genera las conoce (tabla online21_key). Escribe en su
 * propia transacción: se puede usar dentro de una consulta de solo lectura.
 */
@Component
class GenioKeys {

  enum Kind {
    PROPERTY,
    MEMBER,
    LEAD
  }

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final Map<String, Long> ids = new ConcurrentHashMap<>();

  GenioKeys(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
    this.jdbc = jdbc;
    this.tx = new TransactionTemplate(transactions);
    this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  long idOf(Kind kind, String key) {
    return idOf(kind, key, List.of());
  }

  /** emails: para reconocer a un asesor que ya estaba vinculado en la plataforma anterior. */
  long idOf(Kind kind, String key, Collection<String> emails) {
    Long known = ids.get(kind + ":" + key);
    if (known != null) {
      return known;
    }
    Long id = tx.execute(s -> resolve(kind, key, emails));
    ids.put(kind + ":" + key, Objects.requireNonNull(id));
    return id;
  }

  /**
   * Número de una propiedad nueva por cualquiera de sus dos claves: la "GI-…" (listingKey) y la interna
   * (resourceKey, null mientras no tiene fotos). Recuerda ambas: si después llega solo una, es la misma.
   */
  long idOfProperty(String listingKey, String resourceKey) {
    if (resourceKey == null || resourceKey.equals(listingKey)) {
      return idOf(Kind.PROPERTY, listingKey);
    }
    String cacheKey = Kind.PROPERTY + ":" + listingKey + "|" + resourceKey;
    Long cached = ids.get(cacheKey);
    if (cached != null) {
      return cached;
    }
    Long id =
        tx.execute(
            s -> {
              Long byListing = find(Kind.PROPERTY, listingKey);
              Long found = byListing != null ? byListing : find(Kind.PROPERTY, resourceKey);
              if (found == null) {
                found = resolve(Kind.PROPERTY, listingKey, List.of());
              }
              jdbc.update(
                  "UPDATE online21_key k SET alias = CASE WHEN k.external_key = ? THEN ? ELSE ? END WHERE k.kind = ? AND k.id = ? AND k.alias IS NULL"
                      + " AND NOT EXISTS (SELECT 1 FROM online21_key o WHERE o.kind = k.kind AND o.id <> k.id AND (o.external_key IN (?, ?) OR o.alias IN (?, ?)))",
                  listingKey, resourceKey, listingKey, Kind.PROPERTY.name(), found, listingKey, resourceKey, listingKey, resourceKey);
              return found;
            });
    ids.put(cacheKey, Objects.requireNonNull(id));
    return id;
  }

  /** Todas las claves conocidas de un número (vacía si no se conoce). */
  List<String> keysOf(Kind kind, long id) {
    return tx.execute(
        s ->
            jdbc.query("SELECT external_key, alias FROM online21_key WHERE kind = ? AND id = ?", (r, i) -> Arrays.asList(r.getString(1), r.getString(2)), kind.name(), id).stream()
                .flatMap(List::stream)
                .filter(Objects::nonNull)
                .toList());
  }

  /** La clave de 21Online de un número de Genera; null si no se conoce. */
  String keyOf(Kind kind, long id) {
    return tx.execute(s -> first(jdbc.queryForList("SELECT external_key FROM online21_key WHERE kind = ? AND id = ?", String.class, kind.name(), id)));
  }

  private Long resolve(Kind kind, String key, Collection<String> emails) {
    Long id = find(kind, key);
    if (id != null) {
      return id;
    }
    for (String email : emails) {
      if (email == null || email.isBlank()) {
        continue;
      }
      String normalized = email.trim().toLowerCase(Locale.ROOT);
      Long previous =
          first(jdbc.queryForList("SELECT id FROM online21_key WHERE kind = ? AND external_key IS NULL AND email = ? ORDER BY id LIMIT 1", Long.class, kind.name(), normalized));
      if (previous != null && jdbc.update("UPDATE online21_key SET external_key = ? WHERE kind = ? AND id = ? AND external_key IS NULL", key, kind.name(), previous) == 1) {
        return previous;
      }
    }
    jdbc.update("INSERT INTO online21_key (kind, external_key) VALUES (?, ?) ON CONFLICT (kind, external_key) DO NOTHING", kind.name(), key);
    return find(kind, key);
  }

  private Long find(Kind kind, String key) {
    return first(jdbc.queryForList("SELECT id FROM online21_key WHERE kind = ? AND (external_key = ? OR alias = ?) ORDER BY id LIMIT 1", Long.class, kind.name(), key, key));
  }

  private static <T> T first(List<T> rows) {
    return rows.isEmpty() ? null : rows.get(0);
  }
}
