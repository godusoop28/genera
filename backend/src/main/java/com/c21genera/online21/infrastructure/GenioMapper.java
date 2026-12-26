package com.c21genera.online21.infrastructure;

import com.c21genera.online21.ListingAttributes;
import com.c21genera.online21.PropertyListings.ListingDraft;
import com.c21genera.online21.PropertyListings.PublishException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Traducción pura entre la API RESO de la nueva 21Online y la forma "Propiedades" que ya usa el resto del
 * módulo (la de la plataforma anterior). La API nueva NO entrega encabezado, calle, número, comisión, tipo
 * de contrato, estacionamientos, niveles ni notas: ver {@link #complete}.
 */
final class GenioMapper {

  /** Nombre de la amenidad de Genera por valor RESO. */
  private static final Map<String, String> AMENITIES =
      Map.ofEntries(
          Map.entry("Garden", "jardin"),
          Map.entry("Balcony", "balcon"),
          Map.entry("Barbecue", "asador"),
          Map.entry("Tennis Court(s)", "canchaTenis"),
          Map.entry("Fitness Center", "gimnasio"),
          Map.entry("Party Room", "salonDeFiestas"),
          Map.entry("Golf Course", "golf"),
          Map.entry("Corner Lot", "esquina"),
          Map.entry("Cistern", "cisterna"),
          Map.entry("Electricity Connected", "luz"),
          Map.entry("Phone Connected", "lineaTelefonica"),
          Map.entry("Cable Connected", "tvCable"),
          Map.entry("Natural Gas Connected", "gasRed"),
          Map.entry("Closed Circuit Camera(s)", "circuitoCerrado"),
          Map.entry("Security System", "alarma"),
          Map.entry("Street Lights", "alumbrado"));

  private static final List<String> FEATURE_LISTS =
      List.of("ExteriorFeatures", "AssociationAmenities", "CommunityFeatures", "LotFeatures", "WaterSource", "Utilities", "SecurityFeatures");

  private static final Pattern MEDIA_OWNER = Pattern.compile("/properties/([0-9a-fA-F-]{36})/");

  private static final String PANEL_URL = "https://app.21online.lat/#/properties/";

  private GenioMapper() {}

  // ---------------------------------------------------------------------------
  // Lectura
  // ---------------------------------------------------------------------------

  /** Clave interna (UUID) de la propiedad: la API la pide para consultar o editar, y solo viene en la ruta de sus fotos. */
  static String resourceKey(JsonNode p) {
    for (JsonNode m : p.path("Media")) {
      Matcher found = MEDIA_OWNER.matcher(m.path("MediaURL").asText(""));
      if (found.find()) {
        return found.group(1);
      }
    }
    return null;
  }

  static ObjectNode toProperty(JsonNode p, long id, Long advisorId, String office) {
    ObjectNode n = JsonNodeFactory.instance.objectNode();
    n.put("id", id);
    n.put("idAfiliados", office);
    String listingKey = p.path("ListingKey").asText();
    if (!listingKey.matches("\\d+")) {
      n.put("clave", listingKey);
    }
    n.put("status", status(p.path("StandardStatus").asText()));
    if (resourceKey(p) != null) {
      n.put("urlPanel", PANEL_URL + resourceKey(p));
    }
    boolean rent = "ForLease".equals(p.path("OperationType").asText());
    n.put("tipoOperacion", rent ? "renta" : "venta");
    n.put("tipoPropiedad", p.path("PropertyType").asText("").startsWith("Commercial") ? "comercial" : "habitacional");
    n.put("subtipoPropiedad", subtype(p.path("PropertySubType").asText("")));
    copy(p, "ListPrice", n, rent ? "precioRenta" : "precioVenta");
    copy(p, "ListPriceCurrency", n, "moneda");
    copy(p, "SubdivisionName", n, "colonia");
    copy(p, "City", n, "municipio");
    copy(p, "StateOrProvince", n, "estado");
    copy(p, "PostalCode", n, "cP");
    copy(p, "UnparsedAddress", n, "direccionCompleta");
    copy(p, "BedroomsTotal", n, "recamaras");
    copy(p, "BathroomsFull", n, "banios");
    copy(p, "BathroomsHalf", n, "mediosBanios");
    copy(p, "LotSizeArea", n, "m2T");
    copy(p, "LivingArea", n, "m2C");
    // La plataforma anterior guardaba el año de construcción en "edad".
    copy(p, "YearBuilt", n, "edad");
    copy(p, "AssociationFee", n, "cuotaMantenimiento");
    copy(p, "AssociationFeeIncludedInListPrice", n, "mantenimientoIncluidoEnPrecio");
    copy(p, "PublicRemarks", n, "descripcion");
    copy(p, "InternetEntireListingDisplayYN", n, "enInternet");
    copy(p, "Latitude", n, "lat");
    copy(p, "Longitude", n, "lon");
    copy(p, "PoolPrivateYN", n, "alberca");
    copy(p, "ModificationTimestamp", n, "fechaModificacion");
    String listed = p.path("OnMarketDate").asText("");
    if (listed.length() == 10) {
      n.put("fechaAlta", listed + "T00:00:00-06:00");
    } else if (!listed.isEmpty() && p.hasNonNull("OnMarketDate")) {
      n.put("fechaAlta", listed);
    }
    if (advisorId != null) {
      n.put("idAsesorExclusiva", advisorId);
    }
    ArrayNode photos = n.putArray("fotos");
    ArrayNode plans = n.putArray("fotosPlanos");
    for (JsonNode m : p.path("Media")) {
      String category = m.path("MediaCategory").asText("photo");
      ArrayNode target = "photo".equals(category) ? photos : "floorplan".equals(category) ? plans : null;
      if (target != null && m.hasNonNull("MediaURL")) {
        target.addObject().put("orden", m.path("Order").asInt()).put("path", m.get("MediaURL").asText());
      }
    }
    amenities(p, n);
    return n;
  }

  private static void amenities(JsonNode p, ObjectNode n) {
    Set<String> found = new LinkedHashSet<>();
    for (String list : FEATURE_LISTS) {
      for (JsonNode v : p.path(list)) {
        String key = AMENITIES.get(v.asText());
        if (key != null) {
          found.add(key);
        }
      }
    }
    if (p.path("CoolingYN").asBoolean()) {
      found.add("aireAcondicionado");
    }
    if (p.path("HeatingYN").asBoolean()) {
      found.add("calefaccion");
    }
    if (p.path("FireplaceYN").asBoolean()) {
      found.add("chimenea");
    }
    if (found.isEmpty()) {
      return;
    }
    ObjectNode values = n.putObject(Online21ListingMapper.AMENITY_VALUES);
    ArrayNode labels = n.putArray(Online21ListingMapper.AMENITY_LABELS);
    ListingAttributes.AMENITIES.stream()
        .filter(a -> found.contains(a.key()))
        .forEach(
            a -> {
              values.put(a.key(), true);
              labels.add(a.label());
            });
  }

  static ObjectNode toUser(JsonNode m, long id) {
    ObjectNode n = JsonNodeFactory.instance.objectNode();
    n.put("id", id);
    copy(m, "MemberFullName", n, "nombreCompleto");
    copy(m, m.hasNonNull("MemberEmail") ? "MemberEmail" : "MemberAccountEmail", n, "email");
    copy(m, "JobTitle", n, "puesto");
    copy(m, "MemberPhone", n, "telMovil");
    for (JsonNode phone : m.path("MemberPhones")) {
      if (phone.path("isWhatsApp").asBoolean() && phone.hasNonNull("number")) {
        n.put("whatsapp", phone.get("number").asText());
        break;
      }
    }
    copy(m, "MemberPhotoURL", n, "fotoPath");
    return n;
  }

  /** Prospecto en la forma de la plataforma anterior; sin id: Genera solo lo muestra. */
  static ObjectNode toProspect(JsonNode l) {
    ObjectNode n = JsonNodeFactory.instance.objectNode();
    String person = (l.path("FirstName").asText("") + " " + (l.hasNonNull("LastName") ? l.get("LastName").asText() : "")).trim();
    n.put("nombre", person.isEmpty() && l.hasNonNull("LegalName") ? l.get("LegalName").asText() : person);
    contact(l.path("Phones"), "number", n, "telefono");
    contact(l.path("Emails"), "email", n, "email");
    copy(l, "ContactMedium", n, "medio");
    copy(l, "Stage", n, "status");
    copy(l, "OriginalEntryTimestamp", n, "fechaAlta");
    return n;
  }

  private static void contact(JsonNode list, String field, ObjectNode n, String target) {
    JsonNode chosen = null;
    for (JsonNode c : list) {
      if (c.hasNonNull(field) && (chosen == null || c.path("isPrimary").asBoolean())) {
        chosen = c;
      }
    }
    if (chosen != null) {
      n.put(target, chosen.get(field).asText());
    }
  }

  private static void copy(JsonNode from, String field, ObjectNode to, String target) {
    if (from.hasNonNull(field)) {
      to.set(target, from.get(field));
    }
  }

  private static String status(String reso) {
    return switch (reso) {
      case "Active", "ComingSoon" -> "enPromocion";
      case "Canceled", "Expired", "Withdrawn" -> "cancelada";
      case "Closed" -> "cerrada";
      case "ActiveUnderContract", "Pending" -> "conIntencion";
      default -> "suspendida";
    };
  }

  private static String subtype(String reso) {
    return switch (reso) {
      case "Condominium" -> "casa-en-condominio";
      case "Apartment" -> "departamento";
      case "Duplex" -> "casa-duplex";
      case "Unimproved Land" -> "terreno";
      case "Retail" -> "local";
      case "Office" -> "oficinas";
      case "Warehouse" -> "nave";
      case "Mixed Use" -> "edificio";
      case "Business" -> "inmueble-productivo";
      case "Ranch" -> "rancho";
      default -> "casa";
    };
  }

  // ---------------------------------------------------------------------------
  // Escritura
  // ---------------------------------------------------------------------------

  static String resoSubtype(String subtype) {
    return switch (subtype == null ? "" : subtype) {
      case "casa", "quinta", "cabana" -> "Single Family Residence";
      case "casa-en-condominio" -> "Condominium";
      case "departamento", "penthouse" -> "Apartment";
      case "casa-duplex" -> "Duplex";
      case "terreno" -> "Unimproved Land";
      case "local" -> "Retail";
      case "oficinas" -> "Office";
      case "bodega", "nave" -> "Warehouse";
      case "edificio" -> "Mixed Use";
      case "inmueble-productivo" -> "Business";
      case "rancho" -> "Ranch";
      default -> null;
    };
  }

  /**
   * Campos RESO de los cambios (claves de la plataforma anterior; null = se vació). current: la ficha
   * actual en esa misma forma, vacía en un alta. Lo que la API nueva no recibe se omite: queda en Genera.
   */
  static Map<String, Object> toReso(Map<String, Object> changes, Map<String, Object> current, String agentKey) {
    Map<String, Object> all = new LinkedHashMap<>(current);
    all.putAll(changes);
    Map<String, Object> out = new LinkedHashMap<>();
    if (changes.containsKey("status")) {
      out.put(
          "StandardStatus",
          switch (String.valueOf(changes.get("status"))) {
            case "enPromocion" -> "Active";
            case "suspendida" -> "Hold";
            case "cancelada" -> "Canceled";
            default -> throw new PublishException("Ese estatus se registra directamente en 21Online.", false);
          });
    }
    if (changes.containsKey("tipoOperacion") || changes.containsKey("tipoPropiedad") || changes.containsKey("subtipoPropiedad")) {
      boolean rent = "renta".equals(all.get("tipoOperacion"));
      String subtype = (String) all.get("subtipoPropiedad");
      boolean commercial = "comercial".equals(all.get("tipoPropiedad"));
      out.put("OperationType", rent ? "ForLease" : "ForSale");
      out.put("PropertyType", "terreno".equals(subtype) ? "Land" : commercial ? (rent ? "Commercial Lease" : "Commercial Sale") : rent ? "Residential Lease" : "Residential");
      if (resoSubtype(subtype) != null) {
        out.put("PropertySubType", resoSubtype(subtype));
      }
    }
    Object price = changes.get("precioRenta") != null ? changes.get("precioRenta") : changes.get("precioVenta");
    if (price != null) {
      out.put("ListPrice", number(price));
    }
    put(changes, "moneda", out, "ListPriceCurrency", false);
    put(changes, "descripcion", out, "PublicRemarks", false);
    put(changes, "colonia", out, "SubdivisionName", false);
    put(changes, "municipio", out, "City", false);
    put(changes, "estado", out, "StateOrProvince", false);
    put(changes, "cP", out, "PostalCode", false);
    if (changes.containsKey("pais")) {
      out.put("Country", "MX");
    }
    if (changes.get("calle") != null || (changes.get("numero") != null && all.get("calle") != null)) {
      out.put("UnparsedAddress", (all.get("calle") + " " + Objects.toString(all.get("numero"), "")).trim());
    }
    put(changes, "recamaras", out, "BedroomsTotal", true);
    put(changes, "banios", out, "BathroomsFull", true);
    put(changes, "mediosBanios", out, "BathroomsHalf", true);
    area(changes, "m2T", out, "LotSizeArea", "LotSizeUnits");
    area(changes, "m2C", out, "LivingArea", "LivingAreaUnits");
    if (changes.containsKey("edad")) {
      BigDecimal age = number(changes.get("edad"));
      // Se captura como años o como año de construcción (así lo guardaba la plataforma anterior).
      out.put("YearBuilt", age == null ? null : age.intValue() < 1000 ? LocalDate.now().getYear() - age.intValue() : age.intValue());
    }
    if (changes.containsKey("cuotaMantenimiento")) {
      BigDecimal fee = number(changes.get("cuotaMantenimiento"));
      out.put("AssociationFee", fee);
      if (fee != null) {
        out.put("AssociationFeeFrequency", "Monthly");
      }
    }
    put(changes, "lat", out, "Latitude", true);
    put(changes, "lon", out, "Longitude", true);
    put(changes, "alberca", out, "PoolPrivateYN", false);
    if (agentKey != null) {
      out.put("ListAgentKey", agentKey);
    }
    return out;
  }

  private static void put(Map<String, Object> from, String field, Map<String, Object> to, String target, boolean number) {
    if (from.containsKey(field)) {
      to.put(target, number ? number(from.get(field)) : from.get(field));
    }
  }

  private static void area(Map<String, Object> from, String field, Map<String, Object> to, String target, String units) {
    if (from.containsKey(field)) {
      BigDecimal value = number(from.get(field));
      to.put(target, value);
      if (value != null) {
        to.put(units, "Square Meters");
      }
    }
  }

  private static BigDecimal number(Object value) {
    return value == null ? null : new BigDecimal(value.toString());
  }

  // ---------------------------------------------------------------------------
  // Lo que la API nueva no entrega
  // ---------------------------------------------------------------------------

  /**
   * Ficha leída de 21Online completada con lo que Genera ya sabía: así una actualización del espejo nunca
   * borra calle, comisión, encabezado, notas y demás datos que la API nueva no devuelve.
   */
  static ListingDraft complete(ListingDraft r, ListingDraft known) {
    // RESO agrupa subtipos (casa/quinta, departamento/penthouse, bodega/nave): si no cambió de grupo, vale el de Genera.
    boolean sameSubtype = known.subtype() != null && Objects.equals(resoSubtype(r.subtype()), resoSubtype(known.subtype()));
    boolean rent = "renta".equals(r.operation());
    Map<String, Object> extras = new TreeMap<>(known.extras());
    r.extras().forEach((k, v) -> {
      if (!ListingAttributes.AMENITIES_KEY.equals(k)) {
        extras.put(k, v);
      }
    });
    if (r.extras().get(ListingAttributes.AMENITIES_KEY) instanceof Map<?, ?> remote) {
      Map<String, Object> merged = new TreeMap<>();
      if (known.extras().get(ListingAttributes.AMENITIES_KEY) instanceof Map<?, ?> mine) {
        mine.forEach((k, v) -> merged.put(String.valueOf(k), v));
      }
      remote.forEach((k, v) -> merged.put(String.valueOf(k), v));
      extras.put(ListingAttributes.AMENITIES_KEY, merged);
    }
    return new ListingDraft(
        r.operation(),
        sameSubtype ? known.propertyType() : r.propertyType(),
        sameSubtype ? known.subtype() : r.subtype(),
        known.contractType(),
        r.status(),
        known.headline() != null ? known.headline() : r.headline(),
        r.description() != null ? r.description() : known.description(),
        rent ? known.salePrice() : r.salePrice() != null ? r.salePrice() : known.salePrice(),
        rent ? (r.rentPrice() != null ? r.rentPrice() : known.rentPrice()) : known.rentPrice(),
        r.currency(),
        known.street(),
        known.number(),
        r.neighborhood(),
        r.municipality(),
        r.state(),
        r.postalCode() != null ? r.postalCode() : known.postalCode(),
        known.hideStreet(),
        known.hideNumber(),
        known.hidePrice(),
        r.bedrooms(),
        r.bathrooms(),
        r.halfBathrooms(),
        known.parking(),
        r.landM2(),
        r.builtM2(),
        known.levels(),
        r.age() != null ? r.age() : known.age(),
        r.maintenanceFee() != null ? r.maintenanceFee() : known.maintenanceFee(),
        known.commission(),
        r.publishOnline(),
        r.advisorOnline21Id(),
        known.integratorId(),
        extras);
  }
}
