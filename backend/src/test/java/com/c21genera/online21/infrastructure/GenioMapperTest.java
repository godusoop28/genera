package com.c21genera.online21.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.c21genera.online21.ListingAttributes;
import com.c21genera.online21.PropertyListings.ListingDraft;
import com.c21genera.online21.PropertyListings.PublishException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Traducción con la API externa (RESO) de la nueva 21Online. */
class GenioMapperTest {

  private static final String UUID = "019ea522-6a9a-7dc4-9aa5-5e3ab01c086e";
  private final ObjectMapper json = new ObjectMapper();

  private JsonNode listing(String key) throws Exception {
    return json.readTree(
        """
        {"ListingKey": "%s", "StandardStatus": "Active", "InternetEntireListingDisplayYN": true, "PropertyType": "Residential", "OperationType": "ForSale",
         "PropertySubType": "Single Family Residence", "ListPrice": 4990000, "ListPriceCurrency": "MXN", "BedroomsTotal": 4, "BathroomsFull": 3, "BathroomsHalf": null,
         "LivingArea": 330.5, "LotSizeArea": 500, "YearBuilt": 1993, "SubdivisionName": "Burgos", "City": "Temixco", "StateOrProvince": "Morelos",
         "PostalCode": null, "ExteriorFeatures": ["Garden"], "AssociationAmenities": null, "CoolingYN": true, "PoolPrivateYN": true,
         "Latitude": 18.89, "Longitude": -99.19, "PublicRemarks": "Bonita casa", "OnMarketDate": "2026-08-01", "ModificationTimestamp": "2026-12-24T04:17:01+00:00",
         "Media": [{"MediaURL": "https://cdn.test/media/properties/%s/b.webp", "Order": 2, "MediaCategory": "photo"},
                   {"MediaURL": "https://cdn.test/media/properties/%s/a.webp", "Order": 1, "MediaCategory": "photo"},
                   {"MediaURL": "https://cdn.test/media/properties/%s/p.webp", "Order": 1, "MediaCategory": "floorplan"}]}
        """
            .formatted(key, UUID, UUID, UUID));
  }

  @Test
  void readsAListingWithItsPreviousNumber() throws Exception {
    JsonNode node = GenioMapper.toProperty(listing("609011"), 609011, 41388L, "649");
    var l = Online21ListingMapper.toListing(node);

    assertThat(l.key()).isEqualTo("609011--649");
    assertThat(l.status()).isEqualTo("enPromocion");
    assertThat(l.salePrice()).isEqualByComparingTo("4990000");
    assertThat(l.rentPrice()).isNull();
    assertThat(l.advisorOnline21Id()).isEqualTo(41388L);
    assertThat(l.photoCount()).isEqualTo(2);
    assertThat(l.createdAt()).isNotNull();
    assertThat(l.panelUrl()).endsWith(UUID);
    assertThat(Online21ListingMapper.photos(node).get(0)).endsWith("a.webp");
    ListingDraft d = Online21ListingMapper.toDraft(node);
    assertThat(d.extras().get(ListingAttributes.AMENITIES_KEY)).isEqualTo(Map.of("jardin", true, "aireAcondicionado", true));
    assertThat(d.extras()).containsEntry("alberca", true).doesNotContainKey(ListingAttributes.FEATURES_TEMPLATE);
  }

  @Test
  void newListingsAreKnownByTheirOwnKeyAlsoForTheBot() throws Exception {
    JsonNode node = GenioMapper.toProperty(listing("GI-CDA77D64BEF3"), 9000001, null, "649");
    var p = Online21PropertyMapper.map(node, null);

    assertThat(p.key()).isEqualTo("GI-CDA77D64BEF3");
    assertThat(CatalogSearch.references("me interesa la gi-cda77d64bef3")).contains("GI-CDA77D64BEF3");
    assertThat(CatalogSearch.matchesReference(p, "GI-CDA77D64BEF3")).isTrue();
  }

  @Test
  void readingAChangeKeepsWhatTheApiDoesNotShare() throws Exception {
    ListingDraft remote = Online21ListingMapper.toDraft(GenioMapper.toProperty(listing("609011"), 609011, 41388L, "649"));
    ListingDraft known =
        new ListingDraft(
            "venta", "habitacional", "quinta", "exclusiva", "enPromocion", "Quinta en Burgos", "vieja", new BigDecimal("5000000"), null, "MXN", "Av. Uno", "12",
            "Burgos", "Temixco", "Morelos", "62580", true, true, false, 4, new BigDecimal("3"), null, 6, null, null, 2, 1993, null, new BigDecimal("5"), true, 41388L, "genera:x",
            Map.of("observacionesOfna", "nota", ListingAttributes.AMENITIES_KEY, Map.of("tinaco", true)));

    ListingDraft d = GenioMapper.complete(remote, known);

    assertThat(d.subtype()).isEqualTo("quinta");
    assertThat(d.headline()).isEqualTo("Quinta en Burgos");
    assertThat(d.street()).isEqualTo("Av. Uno");
    assertThat(d.commission()).isEqualByComparingTo("5");
    assertThat(d.contractType()).isEqualTo("exclusiva");
    assertThat(d.parking()).isEqualTo(6);
    assertThat(d.postalCode()).isEqualTo("62580");
    assertThat(d.salePrice()).isEqualByComparingTo("4990000");
    assertThat(d.description()).isEqualTo("Bonita casa");
    assertThat(d.extras()).containsEntry("observacionesOfna", "nota");
    assertThat(d.extras().get(ListingAttributes.AMENITIES_KEY)).isEqualTo(Map.of("tinaco", true, "jardin", true, "aireAcondicionado", true));
  }

  @Test
  void sendsOnlyWhatChangedAndOnlyWhatTheApiAccepts() {
    Map<String, Object> changes = new HashMap<>();
    changes.put("precioVenta", "4500000");
    changes.put("recamaras", null);
    changes.put("comision", "6");
    changes.put("encabezado", "Otro");

    Map<String, Object> body = GenioMapper.toReso(changes, Map.of("tipoOperacion", "venta"), null);

    assertThat(body).containsOnlyKeys("ListPrice", "BedroomsTotal").containsEntry("ListPrice", new BigDecimal("4500000")).containsEntry("BedroomsTotal", null);
    assertThat(GenioMapper.toReso(Map.of("comision", "6"), Map.of(), null)).isEmpty();
  }

  @Test
  void operationChangeUsesTheCurrentSubtype() {
    Map<String, Object> body =
        GenioMapper.toReso(Map.of("tipoOperacion", "renta", "precioRenta", "20000"), Map.of("tipoPropiedad", "comercial", "subtipoPropiedad", "local"), "agente");

    assertThat(body)
        .containsEntry("OperationType", "ForLease")
        .containsEntry("PropertyType", "Commercial Lease")
        .containsEntry("PropertySubType", "Retail")
        .containsEntry("ListAgentKey", "agente");
  }

  @Test
  void statusesTheApiRejectsAreExplained() {
    assertThat(GenioMapper.toReso(Map.of("status", "cancelada"), Map.of(), null)).containsEntry("StandardStatus", "Canceled");
    assertThatThrownBy(() -> GenioMapper.toReso(Map.of("status", "cerrada"), Map.of(), null)).isInstanceOf(PublishException.class);
  }

  @Test
  void neverSendsWhatTheNewApiDoesNotReceiveNorBlanksTheAddress() {
    java.util.Map<String, Object> changes = new java.util.HashMap<>();
    for (String field : java.util.List.of("encabezado", "calle", "numero", "comision", "tipoComision", "tipoDeContrato", "estacionamientos", "nivelesConstruidos", "ocultarCalleInternet")) {
      changes.put(field, null);
    }
    org.assertj.core.api.Assertions.assertThat(GenioMapper.toReso(changes, java.util.Map.of(), null)).isEmpty();
  }
}
