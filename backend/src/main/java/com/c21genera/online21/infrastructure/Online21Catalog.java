package com.c21genera.online21.infrastructure;

import com.c21genera.online21.CapturedInventory;
import com.c21genera.online21.CapturedInventory.Captured;
import com.c21genera.online21.PropertyCatalog;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Índice en memoria del inventario en promoción de 21Online. Se recarga cada
 * {@code app.online21.refresh-interval} (15 min por defecto) y la ficha de una
 * propiedad concreta se consulta en vivo para tener precio y estatus al día.
 * Lo registrado en Genera ({@link CapturedInventory}) se lee en cada consulta.
 *
 * <p>Un solo proceso en Render: no hace falta guardar el índice en la base de
 * datos. Si 21Online no responde se conserva el último índice bueno.
 */
@Service
class Online21Catalog implements PropertyCatalog {

  private static final Logger log = LoggerFactory.getLogger(Online21Catalog.class);

  /** Prefijo de la clave con la que se numeran las propiedades que solo existen en Genera. */
  private static final String GENERA_KEY = "GENERA:";

  private final Online21Client client;
  private final Online21Properties properties;
  private final CapturedInventory captured;
  private final GenioKeys keys;
  private final Clock clock;
  private final AtomicBoolean refreshing = new AtomicBoolean(false);
  private volatile List<CatalogProperty> index = List.of();
  private volatile Instant loadedAt;

  Online21Catalog(Online21Client client, Online21Properties properties, CapturedInventory captured, GenioKeys keys, Clock clock) {
    this.client = client;
    this.properties = properties;
    this.captured = captured;
    this.keys = keys;
    this.clock = clock;
  }

  @Override
  public boolean available() {
    return client.configured() || !genera().isEmpty();
  }

  @Scheduled(fixedDelayString = "${app.online21.refresh-interval:PT15M}", initialDelayString = "PT40S")
  void scheduledRefresh() {
    if (client.configured()) {
      refresh();
    }
  }

  /** Recarga el índice completo (paginado). Devuelve cuántas propiedades quedaron. */
  int refresh() {
    if (!refreshing.compareAndSet(false, true)) {
      return index.size();
    }
    try {
      List<CatalogProperty> loaded = new ArrayList<>();
      for (int page = 1; page <= properties.maxPages(); page++) {
        List<JsonNode> items = client.propertiesPage(page);
        if (items.isEmpty()) {
          break;
        }
        for (JsonNode item : items) {
          loaded.add(Online21PropertyMapper.map(item, properties.publicUrlTemplate()));
        }
      }
      index = List.copyOf(loaded);
      loadedAt = clock.instant();
      log.info("Inventario de 21Online actualizado: {} propiedades en promoción", loaded.size());
    } catch (RuntimeException e) {
      // Sin datos del cuerpo: puede traer información de dueños.
      log.warn("No se pudo actualizar el inventario de 21Online ({}); se conserva el anterior ({} propiedades)", e.getClass().getSimpleName(), index.size());
    } finally {
      refreshing.set(false);
    }
    return index.size();
  }

  private List<CatalogProperty> currentIndex() {
    if (loadedAt == null && client.configured()) {
      refresh();
    }
    return merge(index, genera());
  }

  /** Lo que Genera tiene en promoción en este momento, por número. Las que no están en 21Online reciben uno propio. */
  private Map<Long, CatalogProperty> genera() {
    Map<Long, CatalogProperty> out = new HashMap<>();
    try {
      for (Captured c : captured.onOffer()) {
        CatalogProperty p = c.property();
        long id = p.id() > 0 ? p.id() : keys.idOf(GenioKeys.Kind.PROPERTY, GENERA_KEY + c.generaId());
        out.put(id, complete(p, id, Online21PropertyMapper.publicUrl(p.id() > 0 ? properties.publicUrlTemplate() : null, id)));
      }
    } catch (RuntimeException e) {
      log.warn("No se pudieron leer las propiedades de Genera ({})", e.getClass().getSimpleName());
    }
    return out;
  }

  private boolean onlyInGenera(long id) {
    return keys.keysOf(GenioKeys.Kind.PROPERTY, id).stream().anyMatch(k -> k.startsWith(GENERA_KEY));
  }

  private static CatalogProperty complete(CatalogProperty p, long id, String url) {
    return new CatalogProperty(
        id, p.key(), p.internalKey(), Online21PropertyMapper.truncate(p.title(), 160), p.operation(), Online21PropertyMapper.subtypeLabel(p.subtype()), p.price(), p.currency(),
        p.street(), p.neighborhood(), p.municipality(), p.state(), p.bedrooms(), p.bathrooms(), p.parking(), p.landM2(), p.builtM2(),
        Online21PropertyMapper.truncate(p.description(), 1200), p.advisorOnline21Id(), url, p.updatedAt(), p.photoUrl(), p.advisorUserId());
  }

  /** Todas las de 21Online más las que solo están en Genera, sin repetir. */
  static List<CatalogProperty> merge(List<CatalogProperty> online21, Map<Long, CatalogProperty> genera) {
    List<CatalogProperty> out = new ArrayList<>();
    Map<Long, CatalogProperty> onlyGenera = new HashMap<>(genera);
    for (CatalogProperty p : online21) {
      out.add(enrich(p, onlyGenera.remove(p.id())));
    }
    out.addAll(onlyGenera.values());
    return List.copyOf(out);
  }

  /** 21Online manda en precio y disponibilidad; Genera completa lo que su API no entrega (encabezado, estacionamientos…). */
  static CatalogProperty enrich(CatalogProperty p, CatalogProperty g) {
    if (g == null) {
      return p;
    }
    return new CatalogProperty(
        p.id(), p.key(), p.internalKey(), g.title() != null && !g.title().isBlank() ? g.title() : p.title(), p.operation(), p.subtype(), p.price(), p.currency(),
        p.street() != null ? p.street() : g.street(),
        p.neighborhood() != null ? p.neighborhood() : g.neighborhood(),
        p.municipality() != null ? p.municipality() : g.municipality(),
        p.state() != null ? p.state() : g.state(),
        p.bedrooms() != null ? p.bedrooms() : g.bedrooms(),
        p.bathrooms() != null ? p.bathrooms() : g.bathrooms(),
        p.parking() != null ? p.parking() : g.parking(),
        p.landM2() != null ? p.landM2() : g.landM2(),
        p.builtM2() != null ? p.builtM2() : g.builtM2(),
        p.description() != null ? p.description() : g.description(),
        p.advisorOnline21Id() != null ? p.advisorOnline21Id() : g.advisorOnline21Id(),
        p.publicUrl(), p.updatedAt(), p.photoUrl() != null ? p.photoUrl() : g.photoUrl(), g.advisorUserId());
  }

  @Override
  public SearchResult search(Criteria criteria, int limit) {
    List<CatalogProperty> current = currentIndex();
    if (current.isEmpty()) {
      return new SearchResult(Status.UNAVAILABLE, 0, List.of());
    }
    List<CatalogProperty> found = CatalogSearch.search(current, criteria, Math.min(limit, 10));
    return new SearchResult(found.isEmpty() ? Status.NOT_FOUND : Status.OK, current.size(), found);
  }

  @Override
  public Lookup find(String reference) {
    if (reference == null || reference.isBlank()) {
      return available() ? Lookup.notFound() : Lookup.unavailable();
    }
    String ref = reference.trim();
    if (ref.matches("\\d{5,8}(--\\d+)?")) {
      long id = Long.parseLong(ref.replaceAll("--.*", ""));
      CatalogProperty local = genera().get(id);
      if (!client.configured()) {
        return local == null ? Lookup.unavailable() : Lookup.of(local);
      }
      try {
        JsonNode node = client.property(id);
        if (node == null) {
          // Nunca publicada: vale lo de Genera. Si ya tenía número de 21Online, es que se retiró allá.
          return local != null && onlyInGenera(id) ? Lookup.of(local) : Lookup.notFound();
        }
        String status = Online21PropertyMapper.text(node, "status");
        if (status != null && !"enPromocion".equals(status)) {
          return Lookup.notFound(); // Cerrada, cancelada o suspendida: no se ofrece.
        }
        return Lookup.of(enrich(Online21PropertyMapper.map(node, properties.publicUrlTemplate()), local));
      } catch (RuntimeException e) {
        log.warn("No se pudo consultar la propiedad {} en 21Online ({})", id, e.getClass().getSimpleName());
        return cached(id).map(Lookup::of).orElseGet(Lookup::unavailable);
      }
    }
    List<CatalogProperty> current = currentIndex();
    if (current.isEmpty()) {
      return Lookup.unavailable();
    }
    return current.stream().filter(p -> CatalogSearch.matchesReference(p, ref)).findFirst().map(Lookup::of).orElseGet(Lookup::notFound);
  }

  @Override
  public Optional<CatalogProperty> cached(long id) {
    return merge(index, genera()).stream().filter(p -> p.id() == id).findFirst();
  }

  @Override
  public List<String> referencesIn(String text) {
    return CatalogSearch.references(text);
  }
}
