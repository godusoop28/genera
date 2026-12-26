package com.c21genera.online21;

import com.c21genera.online21.PropertyCatalog.CatalogProperty;
import java.util.List;
import java.util.UUID;

/**
 * Propiedades en promoción registradas en Genera (módulo leads), para que el catálogo que consulta el
 * asistente incluya también las que aún no están en 21Online.
 */
public interface CapturedInventory {

  List<Captured> onOffer();

  /** property.id() es 0 si todavía no tiene número de 21Online; property.subtype() es el código ("casa"). */
  record Captured(UUID generaId, CatalogProperty property) {}
}
