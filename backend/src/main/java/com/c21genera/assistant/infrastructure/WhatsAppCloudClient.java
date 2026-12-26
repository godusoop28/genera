package com.c21genera.assistant.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Envío por WhatsApp Cloud API (graph.facebook.com/{version}/{phone_number_id}/messages)
 * y validación de la firma de los webhooks. Nunca registra el token.
 */
@Component
public class WhatsAppCloudClient {

  private static final Logger log = LoggerFactory.getLogger(WhatsAppCloudClient.class);

  /** Resultado de un envío. uncertain = no se sabe si llegó (tiempo de espera): no se reenvía solo. */
  public record SendResult(boolean ok, String messageId, String error, boolean retryable, boolean uncertain) {}

  /** Error 131030: el número de prueba de Meta solo escribe a los teléfonos agregados en su lista. */
  static final String NOT_IN_ALLOWED_LIST = "El teléfono no está en la lista de destinatarios del número de prueba de Meta";

  private final WhatsAppProperties properties;
  private final ObjectMapper objectMapper;
  private final RestClient restClient;
  private final PropertyPhotoLoader photos;

  WhatsAppCloudClient(WhatsAppProperties properties, ObjectMapper objectMapper, PropertyPhotoLoader photos) {
    this.photos = photos;
    this.properties = properties;
    this.objectMapper = objectMapper;
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
    factory.setReadTimeout(Duration.ofSeconds(20));
    RestClient.Builder builder = RestClient.builder().baseUrl("https://graph.facebook.com/" + properties.apiVersion()).requestFactory(factory);
    if (properties.canSend()) {
      builder.defaultHeader("Authorization", "Bearer " + properties.accessToken().trim());
    }
    this.restClient = builder.build();
  }

  public boolean canSend() {
    return properties.canSend();
  }

  public SendResult sendText(String to, String text) {
    return sendWithFallback(to, number -> sendTextTo(number, text));
  }

  /** Foto con texto al pie. Si la foto no se puede preparar o subir, se manda solo el texto (con su liga). */
  public SendResult sendPhoto(String to, String caption, String photoUrl) {
    String mediaId = canSend() ? uploadPhoto(photoUrl) : null;
    if (mediaId == null) {
      return sendText(to, caption);
    }
    String text = caption.length() > 1024 ? caption.substring(0, 1024) : caption;
    return sendWithFallback(to, number -> send(Map.of("messaging_product", "whatsapp", "to", number, "type", "image", "image", Map.of("id", mediaId, "caption", text))));
  }

  private String uploadPhoto(String url) {
    byte[] jpeg = photos.jpeg(url);
    if (jpeg == null) {
      return null;
    }
    try {
      HttpHeaders fileHeaders = new HttpHeaders();
      fileHeaders.setContentType(MediaType.IMAGE_JPEG);
      ByteArrayResource file =
          new ByteArrayResource(jpeg) {
            @Override
            public String getFilename() {
              return "propiedad.jpg";
            }
          };
      LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
      form.add("messaging_product", "whatsapp");
      form.add("type", "image/jpeg");
      form.add("file", new HttpEntity<>(file, fileHeaders));
      String raw = restClient.post().uri("/{phone}/media", properties.phoneNumberId()).contentType(MediaType.MULTIPART_FORM_DATA).body(form).retrieve().body(String.class);
      return objectMapper.readTree(raw).path("id").asText(null);
    } catch (RestClientResponseException e) {
      log.warn("WhatsApp: no se pudo subir una foto ({}: {})", e.getStatusCode().value(), errorMessage(e.getResponseBodyAsString()));
    } catch (java.io.IOException | RuntimeException e) {
      log.warn("WhatsApp: no se pudo subir una foto ({})", e.getClass().getSimpleName());
    }
    return null;
  }

  private SendResult sendWithFallback(String to, Function<String, SendResult> attempt) {
    SendResult result = attempt.apply(to);
    String alternative = withoutMobileOne(to);
    // Meta entrega los celulares de México como 521…, pero la lista de destinatarios del número
    // de prueba puede guardarlos como 52…. El rechazo es definitivo: no se envió nada todavía.
    return alternative != null && !result.ok() && result.error() != null && result.error().contains(NOT_IN_ALLOWED_LIST) ? attempt.apply(alternative) : result;
  }

  private SendResult sendTextTo(String to, String text) {
    return send(Map.of("messaging_product", "whatsapp", "to", to, "type", "text", "text", Map.of("preview_url", true, "body", text)));
  }

  /** 521 + 10 dígitos → 52 + 10 dígitos; null si no es un celular de México con ese formato. */
  static String withoutMobileOne(String waId) {
    return waId != null && waId.matches("521\\d{10}") ? "52" + waId.substring(3) : null;
  }

  /** Plantilla aprobada con un parámetro de cuerpo (para avisar al asesor fuera de la ventana de 24 h). */
  public SendResult sendTemplate(String to, String template, String language, String bodyParam) {
    String param = bodyParam.replaceAll("[\\n\\t]+", " · ").replaceAll(" {4,}", "   ");
    return send(
        Map.of(
            "messaging_product", "whatsapp",
            "to", to,
            "type", "template",
            "template",
                Map.of(
                    "name", template,
                    "language", Map.of("code", language),
                    "components", List.of(Map.of("type", "body", "parameters", List.of(Map.of("type", "text", "text", param)))))));
  }

  private SendResult send(Map<String, Object> payload) {
    if (!canSend()) {
      return new SendResult(false, null, "WhatsApp Cloud API no está configurada", false, false);
    }
    try {
      String raw = restClient.post().uri("/{phone}/messages", properties.phoneNumberId()).contentType(MediaType.APPLICATION_JSON).body(objectMapper.writeValueAsString(payload)).retrieve().body(String.class);
      JsonNode node = objectMapper.readTree(raw);
      String id = node.path("messages").path(0).path("id").asText(null);
      return new SendResult(true, id, null, false, false);
    } catch (RestClientResponseException e) {
      int status = e.getStatusCode().value();
      String message = errorMessage(e.getResponseBodyAsString());
      return new SendResult(false, null, "WhatsApp " + status + ": " + message, status == 429 || status >= 500, false);
    } catch (ResourceAccessException e) {
      return new SendResult(false, null, "Sin respuesta de WhatsApp (pudo haberse entregado)", false, true);
    } catch (java.io.IOException e) {
      return new SendResult(true, null, null, false, false);
    }
  }

  private String errorMessage(String body) {
    try {
      JsonNode error = objectMapper.readTree(body).path("error");
      String text = error.path("message").asText("");
      int code = error.path("code").asInt(0);
      // 131047: fuera de la ventana de 24 h; solo se puede escribir con plantilla.
      if (code == 131030) {
        return NOT_IN_ALLOWED_LIST;
      }
      return code == 131047 ? "Fuera de la ventana de 24 h de WhatsApp: hace falta una plantilla aprobada" : (text.length() > 200 ? text.substring(0, 200) : text);
    } catch (java.io.IOException | RuntimeException e) {
      return "error desconocido";
    }
  }

  /** Valida X-Hub-Signature-256 ("sha256=<hex>") con el App Secret de Meta, en tiempo constante. */
  /** Conecta una cuenta de WhatsApp con esta app; sin esto Meta no manda sus mensajes al webhook. Repetirlo no hace daño. */
  public SendResult subscribeAccount(String accountId) {
    try {
      restClient.post().uri("/{account}/subscribed_apps", accountId).retrieve().toBodilessEntity();
      return new SendResult(true, null, null, false, false);
    } catch (RestClientResponseException e) {
      return new SendResult(false, null, "WhatsApp " + e.getStatusCode().value() + ": " + errorMessage(e.getResponseBodyAsString()), false, false);
    } catch (ResourceAccessException e) {
      return new SendResult(false, null, "Sin respuesta de WhatsApp", true, true);
    }
  }

  public boolean hasAppSecret() {
    return properties.appSecret() != null && !properties.appSecret().isBlank();
  }

  public boolean validSignature(byte[] body, String header) {
    String secret = properties.appSecret();
    if (secret == null || secret.isBlank() || header == null || !header.startsWith("sha256=")) {
      return false;
    }
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      byte[] expected = mac.doFinal(body);
      byte[] given = HexFormat.of().parseHex(header.substring(7));
      return MessageDigest.isEqual(expected, given);
    } catch (Exception e) {
      return false;
    }
  }

  public boolean verifyTokenMatches(String token) {
    String expected = properties.verifyToken();
    return expected != null && !expected.isBlank() && token != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
  }
}
