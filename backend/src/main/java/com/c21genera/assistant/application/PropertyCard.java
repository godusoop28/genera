package com.c21genera.assistant.application;

import com.c21genera.online21.PropertyCatalog.CatalogProperty;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Ficha corta de una propiedad para WhatsApp: foto con precio, datos y liga. La arma el sistema con
 * lo que dice el inventario, no la IA, para que precio y liga sean siempre los reales.
 */
record PropertyCard(String text, String photoUrl) {

  static List<PropertyCard> of(List<CatalogProperty> properties) {
    List<PropertyCard> out = new ArrayList<>();
    for (int i = 0; i < properties.size(); i++) {
      out.add(new PropertyCard(textOf(properties.get(i), properties.size() > 1 ? i + 1 : 0), properties.get(i).photoUrl()));
    }
    return out;
  }

  private static String textOf(CatalogProperty p, int option) {
    List<String> lines = new ArrayList<>();
    String title = p.title().replace("*", "").strip();
    lines.add("*" + (option > 0 ? "Opción " + option + ": " : "") + title + "*");
    lines.add(p.price() == null ? "Precio a consultar" : AssistantTools.money(p.price(), p.currency()) + ("renta".equalsIgnoreCase(p.operation()) ? " al mes" : ""));
    String place = join(", ", p.neighborhood(), p.municipality());
    if (!place.isEmpty()) {
      lines.add("📍 " + place);
    }
    String data =
        join(
            " · ",
            p.bedrooms() == null ? null : p.bedrooms() + (p.bedrooms() == 1 ? " recámara" : " recámaras"),
            p.bathrooms() == null ? null : number(p.bathrooms()) + (p.bathrooms().compareTo(BigDecimal.ONE) == 0 ? " baño" : " baños"),
            p.builtM2() == null ? null : number(p.builtM2()) + " m² construidos",
            p.landM2() == null ? null : number(p.landM2()) + " m² de terreno");
    if (!data.isEmpty()) {
      lines.add(data);
    }
    lines.add("Núm. " + p.id());
    if (p.publicUrl() != null) {
      lines.add(p.publicUrl());
    }
    return String.join("\n", lines);
  }

  private static String number(BigDecimal value) {
    return value.stripTrailingZeros().toPlainString();
  }

  private static String join(String separator, String... parts) {
    List<String> out = new ArrayList<>();
    for (String part : parts) {
      if (part != null && !part.isBlank()) {
        out.add(part);
      }
    }
    return String.join(separator, out);
  }
}
