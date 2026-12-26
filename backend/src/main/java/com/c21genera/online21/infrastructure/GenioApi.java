package com.c21genera.online21.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * HTTP de la API externa de la nueva 21Online (RESO; documentación en
 * {@code <api-url>/api/v1/external/docs}). OAuth2 client_credentials: el token dura una hora y se renueva
 * solo. Nunca registra credenciales ni cuerpos.
 */
@Component
class GenioApi {

  static final String ROOT = "/api/v1/external/";
  private static final int MAX_PAGES = 50;

  private final Online21Properties properties;
  private final ObjectMapper objectMapper;
  private final Clock clock;
  private final RestClient http;
  private String token;
  private Instant tokenUntil = Instant.EPOCH;

  GenioApi(Online21Properties properties, ObjectMapper objectMapper, Clock clock) {
    this.properties = properties;
    this.objectMapper = objectMapper;
    this.clock = clock;
    JdkClientHttpRequestFactory factory =
        new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
    factory.setReadTimeout(properties.timeout());
    this.http = RestClient.builder().baseUrl(properties.apiUrl()).requestFactory(factory).build();
  }

  boolean configured() {
    return properties.newPlatform();
  }

  /** Todos los elementos de una colección (sigue nextLink). query: "a=b&c=d" ya codificada, o vacía. */
  List<JsonNode> all(String resource, String query) {
    List<JsonNode> out = new ArrayList<>();
    URI base = URI.create(properties.apiUrl());
    URI next = base.resolve(ROOT + resource + "?top=200" + (query.isEmpty() ? "" : "&" + query));
    for (int page = 0; page < MAX_PAGES; page++) {
      JsonNode root = send(HttpMethod.GET, next, null);
      JsonNode value = root == null ? null : root.get("value");
      if (value == null || !value.isArray()) {
        throw new IllegalStateException("Respuesta de 21Online sin lista de resultados");
      }
      value.forEach(out::add);
      if (!root.hasNonNull("nextLink")) {
        return out;
      }
      next = base.resolve(root.get("nextLink").asText());
      if (!base.getHost().equalsIgnoreCase(next.getHost()) || !base.getScheme().equalsIgnoreCase(next.getScheme())) {
        throw new IllegalStateException("21Online devolvió una página de otro servidor");
      }
    }
    // Una lista incompleta haría ver como retiradas las propiedades que faltan.
    throw new IllegalStateException("21Online devolvió demasiadas páginas");
  }

  JsonNode post(String path, Map<String, Object> body) {
    return send(HttpMethod.POST, URI.create(properties.apiUrl()).resolve(ROOT + path), body);
  }

  JsonNode patch(String path, Map<String, Object> body) {
    return send(HttpMethod.PATCH, URI.create(properties.apiUrl()).resolve(ROOT + path), body);
  }

  private JsonNode send(HttpMethod method, URI uri, Map<String, Object> body) {
    String payload = body == null ? null : write(body);
    Supplier<String> call =
        () -> {
          RestClient.RequestBodySpec request = http.method(method).uri(uri).header("Authorization", "Bearer " + token()).accept(MediaType.APPLICATION_JSON);
          if (payload != null) {
            request.contentType(method == HttpMethod.PATCH ? MediaType.valueOf("application/merge-patch+json") : MediaType.APPLICATION_JSON).body(payload);
          }
          return request.retrieve().body(String.class);
        };
    String response;
    try {
      response = call.get();
    } catch (RestClientResponseException e) {
      if (e.getStatusCode().value() != 401) {
        throw e;
      }
      // Token revocado antes de tiempo (p. ej. al cambiar los permisos): se pide otro una sola vez.
      forgetToken();
      response = call.get();
    }
    return response == null || response.isBlank() ? null : read(response);
  }

  private synchronized void forgetToken() {
    tokenUntil = Instant.EPOCH;
  }

  private synchronized String token() {
    if (clock.instant().isBefore(tokenUntil)) {
      return token;
    }
    LinkedMultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("grant_type", "client_credentials");
    form.add("client_id", properties.clientId().trim());
    form.add("client_secret", properties.clientSecret().trim());
    JsonNode body = read(http.post().uri("/oauth2/token").contentType(MediaType.APPLICATION_FORM_URLENCODED).accept(MediaType.APPLICATION_JSON).body(form).retrieve().body(String.class));
    if (!body.hasNonNull("access_token")) {
      throw new IllegalStateException("21Online no devolvió un token de acceso");
    }
    token = body.get("access_token").asText();
    tokenUntil = clock.instant().plusSeconds(Math.max(30, body.path("expires_in").asLong(3600) - 120));
    return token;
  }

  private String write(Object value) {
    try {
      return objectMapper.writeValueAsString(value);
    } catch (java.io.IOException e) {
      throw new IllegalStateException("No se pudo armar la solicitud a 21Online", e);
    }
  }

  private JsonNode read(String body) {
    try {
      return objectMapper.readTree(body);
    } catch (java.io.IOException | IllegalArgumentException e) {
      throw new IllegalStateException("Respuesta de 21Online ilegible", e);
    }
  }
}
