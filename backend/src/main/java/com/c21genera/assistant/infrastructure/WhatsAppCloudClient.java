package com.c21genera.assistant.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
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

  private static final String BASE_URL = "https://graph.facebook.com/";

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
    RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL + properties.apiVersion()).requestFactory(factory);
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
    return jpeg == null ? null : upload(jpeg, MediaType.IMAGE_JPEG, "propiedad.jpg");
  }

  /** Sube un PDF para enviarlo; null si Meta no lo aceptó. */
  public String uploadPdf(byte[] pdf) {
    return upload(pdf, MediaType.APPLICATION_PDF, "ficha.pdf");
  }

  private String upload(byte[] content, MediaType type, String name) {
    try {
      HttpHeaders fileHeaders = new HttpHeaders();
      fileHeaders.setContentType(type);
      ByteArrayResource file =
          new ByteArrayResource(content) {
            @Override
            public String getFilename() {
              return name;
            }
          };
      LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
      form.add("messaging_product", "whatsapp");
      form.add("type", type.toString());
      form.add("file", new HttpEntity<>(file, fileHeaders));
      String raw = restClient.post().uri("/{phone}/media", properties.phoneNumberId()).contentType(MediaType.MULTIPART_FORM_DATA).body(form).retrieve().body(String.class);
      return objectMapper.readTree(raw).path("id").asText(null);
    } catch (RestClientResponseException e) {
      log.warn("WhatsApp: no se pudo subir {} ({}: {})", name, e.getStatusCode().value(), errorMessage(e.getResponseBodyAsString()));
    } catch (java.io.IOException | RuntimeException e) {
      log.warn("WhatsApp: no se pudo subir {} ({})", name, e.getClass().getSimpleName());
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

  public SendResult sendDocument(String to, String mediaId, String fileName) {
    return sendWithFallback(
        to, number -> send(Map.of("messaging_product", "whatsapp", "to", number, "type", "document", "document", Map.of("id", mediaId, "filename", fileName))));
  }

  /** Aviso al asesor con la plantilla aprobada; con mediaId lleva la ficha en PDF. */
  public SendResult sendAdvisorTemplate(String to, List<String> params, String mediaId, String fileName) {
    List<Object> components = new ArrayList<>();
    if (mediaId != null) {
      components.add(Map.of("type", "header", "parameters", List.of(Map.of("type", "document", "document", Map.of("id", mediaId, "filename", fileName)))));
    }
    components.add(Map.of("type", "body", "parameters", params.stream().map(p -> Map.of("type", "text", "text", p)).toList()));
    String name = mediaId != null ? AdvisorTemplates.withSheet(properties.advisorTemplate()) : properties.advisorTemplate();
    Map<String, Object> template = Map.of("name", name, "language", Map.of("code", properties.advisorTemplateLanguage()), "components", components);
    return sendWithFallback(to, number -> send(Map.of("messaging_product", "whatsapp", "to", number, "type", "template", "template", template)));
  }

  /** Registra en una cuenta las plantillas de aviso que falten y deja en el registro en qué estado las tiene Meta. */
  void ensureAdvisorTemplates(String accountId) {
    for (boolean sheet : new boolean[] {false, true}) {
      String name = sheet ? AdvisorTemplates.withSheet(properties.advisorTemplate()) : properties.advisorTemplate();
      try {
        String raw = restClient.get().uri("/{account}/message_templates?name={name}&fields=name,status,language,rejected_reason", accountId, name).retrieve().body(String.class);
        String status = null;
        for (JsonNode t : objectMapper.readTree(raw).path("data")) {
          if (name.equals(t.path("name").asText()) && properties.advisorTemplateLanguage().equals(t.path("language").asText())) {
            status = t.path("status").asText() + (t.path("rejected_reason").asText("NONE").equals("NONE") ? "" : " (" + t.path("rejected_reason").asText() + ")");
          }
        }
        if (status == null) {
          Map<String, Object> definition = AdvisorTemplates.definition(name, properties.advisorTemplateLanguage(), sheet ? uploadSample(AdvisorTemplates.samplePdf()) : null);
          String created =
              restClient.post().uri("/{account}/message_templates", accountId).contentType(MediaType.APPLICATION_JSON).body(objectMapper.writeValueAsString(definition)).retrieve().body(String.class);
          status = "enviada a revisión, " + objectMapper.readTree(created).path("status").asText();
        }
        log.info("WhatsApp: plantilla {} en la cuenta {}: {}", name, accountId, status);
      } catch (RestClientResponseException e) {
        log.warn("WhatsApp: no se pudo registrar la plantilla {} en la cuenta {} ({}: {})", name, accountId, e.getStatusCode().value(), templateError(e.getResponseBodyAsString()));
      } catch (java.io.IOException | RuntimeException e) {
        log.warn("WhatsApp: no se pudo registrar la plantilla {} en la cuenta {} ({})", name, accountId, e.getClass().getSimpleName());
      }
    }
  }

  /** Las plantillas con documento piden un archivo de muestra, que se sube a la app y no al número. */
  private String uploadSample(byte[] pdf) throws java.io.IOException {
    String app = objectMapper.readTree(restClient.get().uri("/app?fields=id").retrieve().body(String.class)).path("id").asText();
    String session =
        objectMapper
            .readTree(
                restClient.post().uri("/{app}/uploads?file_name=ficha.pdf&file_length={size}&file_type={type}", app, pdf.length, "application/pdf").retrieve().body(String.class))
            .path("id")
            .asText();
    // El id trae "?sig=…": se arma la dirección completa para que no se vuelva a codificar.
    String raw =
        restClient
            .post()
            .uri(URI.create(BASE_URL + properties.apiVersion() + "/" + session))
            .header("Authorization", "OAuth " + properties.accessToken().trim())
            .header("file_offset", "0")
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(pdf)
            .retrieve()
            .body(String.class);
    return objectMapper.readTree(raw).path("h").asText();
  }

  private String templateError(String body) {
    try {
      String detail = objectMapper.readTree(body).path("error").path("error_user_msg").asText("");
      return detail.isBlank() ? errorMessage(body) : detail;
    } catch (java.io.IOException e) {
      return "error desconocido";
    }
  }

  /** Plantilla aprobada con un parámetro de cuerpo (encuesta al cliente fuera de la ventana de 24 h). */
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
