package com.c21genera.online21.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.c21genera.online21.CapturedInventory;
import com.c21genera.online21.CapturedInventory.Captured;
import com.c21genera.online21.PropertyCatalog.CatalogProperty;
import com.c21genera.online21.PropertyCatalog.Operation;
import com.c21genera.online21.PropertyCatalog.Status;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/** El asistente ve lo de Genera y lo de 21Online, sin repetir. */
class Online21CatalogMergedTest {

  private static final long OWN = 9_000_050;

  private final Online21Client client = mock(Online21Client.class);
  private final Online21Properties properties = mock(Online21Properties.class);
  private final CapturedInventory captured = mock(CapturedInventory.class);
  private final GenioKeys keys = mock(GenioKeys.class);
  private final Online21Catalog catalog = new Online21Catalog(client, properties, captured, keys, Clock.systemUTC());

  @BeforeEach
  void setUp() throws Exception {
    JsonNode node =
        new ObjectMapper()
            .readTree(
                "{\"id\":618971,\"status\":\"enPromocion\",\"tipoOperacion\":\"venta\",\"subtipoPropiedad\":\"casa\",\"precioVenta\":\"1850000\",\"colonia\":\"Tequesquitengo\",\"municipio\":\"Jojutla\"}");
    when(properties.maxPages()).thenReturn(5);
    when(properties.publicUrlTemplate()).thenReturn("https://example.test/propiedad/{id}");
    when(client.configured()).thenReturn(true);
    when(client.propertiesPage(1)).thenReturn(List.of(node));
    when(client.property(618971)).thenReturn(node);
    when(keys.idOf(eq(GenioKeys.Kind.PROPERTY), startsWith("GENERA:"))).thenReturn(OWN);
    when(keys.keysOf(any(), anyLong())).thenReturn(List.of());
    when(keys.keysOf(GenioKeys.Kind.PROPERTY, OWN)).thenReturn(List.of("GENERA:x"));
    when(captured.onOffer()).thenReturn(List.of(local(618971, "Tequesquitengo", 1), local(0, "Burgos", 2_000_000)));
  }

  @Test
  void searchesBothWithoutDuplicates() {
    var all = catalog.search("casa", Operation.ANY, 10);
    assertThat(all.inventorySize()).isEqualTo(2);
    assertThat(all.candidates()).extracting(CatalogProperty::id).containsExactlyInAnyOrder(618971L, OWN);
    // 21Online manda en el precio y Genera completa lo que falta.
    CatalogProperty shared = catalog.find("618971").property().orElseThrow();
    assertThat(shared.price()).isEqualByComparingTo("1850000");
    assertThat(shared.parking()).isEqualTo(2);
    assertThat(shared.publicUrl()).isEqualTo("https://example.test/propiedad/618971");
  }

  @Test
  void propertyOnlyInGeneraIsFoundWithoutInventingALink() {
    CatalogProperty p = catalog.find(Long.toString(OWN)).property().orElseThrow();
    assertThat(p.neighborhood()).isEqualTo("Burgos");
    assertThat(p.subtype()).isEqualTo("Casa");
    assertThat(p.publicUrl()).isNull();
  }

  @Test
  void generaStillAnswersWhen21OnlineIsDown() {
    when(client.propertiesPage(1)).thenThrow(new IllegalStateException("caída"));
    assertThat(catalog.search("casa en Burgos", Operation.SALE, 10).candidates()).extracting(CatalogProperty::id).contains(OWN);
  }

  @Test
  void propertyRetiredFrom21OnlineIsNotOffered() {
    when(client.property(618971)).thenReturn(null);
    assertThat(catalog.find("618971").status()).isEqualTo(Status.NOT_FOUND);
  }

  @Test
  void defaultPublicLinkSurvivesPlaceholderResolution() throws Exception {
    var env = new StandardEnvironment();
    new YamlPropertySourceLoader().load("app", new ClassPathResource("application.yml")).forEach(env.getPropertySources()::addLast);
    assertThat(Online21PropertyMapper.publicUrl(env.getProperty("app.online21.public-url-template"), 618971)).isEqualTo("https://century21mexico.com/propiedad/618971");
  }

  private static Captured local(long id, String neighborhood, long price) {
    return new Captured(
        UUID.randomUUID(),
        new CatalogProperty(
            id, null, null, "Casa en " + neighborhood, "venta", "casa", BigDecimal.valueOf(price), "MXN", null, neighborhood, "Temixco", "Morelos", 3, BigDecimal.ONE, 2, null, null, null, null, null, null));
  }
}
