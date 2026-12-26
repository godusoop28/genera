package com.c21genera.assistant.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Contrato entre el backend y el modelo (igual que Inova,
 * lib/conversation/assistant-contract.ts): herramientas acotadas con JSON
 * Schema estricto y el esquema de la salida final. Nada de SQL, URLs
 * arbitrarias, elegir asesor ni escribir estados de éxito: la IA propone,
 * el backend decide.
 */
public final class AssistantContract {

  private AssistantContract() {}

  public static final int MAX_ROUNDS = 6;
  /** Fichas con foto por respuesta. */
  public static final int MAX_CARDS = 3;
  public static final int MAX_TOOL_CALLS = 8;
  public static final int MAX_CORRECTIONS = 1;
  public static final int HISTORY_MESSAGES = 40;
  public static final int MAX_OUTPUT_TOKENS = 2500;

  public static final List<String> TOOL_NAMES =
      List.of("search_properties", "get_property", "check_assignment", "request_commercial_handoff", "request_management", "request_human");

  private static Map<String, Object> obj(Map<String, Object> properties, List<String> required) {
    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");
    schema.put("properties", properties);
    schema.put("required", required);
    schema.put("additionalProperties", false);
    return schema;
  }

  private static Map<String, Object> str(String description) {
    return description == null ? Map.of("type", "string") : Map.of("type", "string", "description", description);
  }

  private static Map<String, Object> nullable(String type, String description) {
    return Map.of("type", List.of(type, "null"), "description", description);
  }

  private static Map<String, Object> tool(String name, String description, Map<String, Object> parameters) {
    Map<String, Object> t = new LinkedHashMap<>();
    t.put("type", "function");
    t.put("name", name);
    t.put("description", description);
    t.put("strict", true);
    t.put("parameters", parameters);
    return t;
  }

  public static final List<Map<String, Object>> TOOLS =
      List.of(
          tool(
              "search_properties",
              "Busca en el inventario completo en promoción de CENTURY 21 Genera (sistema Genera y 21Online) y devuelve hasta 10 ordenadas por parecido con lo que pide el cliente, aunque no cumplan todo. Llena cada criterio que conozcas. Sirve también para encontrar una por número, clave o enlace (en query). No afirmes cuál vio el cliente sin que lo confirme.",
              obj(
                  Map.of(
                      "query", nullable("string", "Número, clave, enlace completo o características que no caben en los demás campos (alberca, jardín, una planta, amueblada). null si no hay."),
                      "operation", Map.of("type", "string", "enum", List.of("sale", "rental", "any")),
                      "property_type", nullable("string", "Tipo en singular: casa, departamento, terreno, local, oficina, bodega… null si no lo dijo."),
                      "location", nullable("string", "Colonia, fraccionamiento o municipio, uno solo por búsqueda. null si no lo dijo."),
                      "min_price", nullable("number", "Precio mínimo en pesos, o null."),
                      "max_price", nullable("number", "Presupuesto máximo en pesos (2 millones = 2000000), o null."),
                      "bedrooms", nullable("integer", "Recámaras que busca, o null."),
                      "exclude", Map.of("type", "array", "items", Map.of("type", "string"), "description", "Números de propiedad que ya le mostraste y no quiere volver a ver; vacío si no hay.")),
                  List.of("query", "operation", "property_type", "location", "min_price", "max_price", "bedrooms", "exclude"))),
          tool(
              "get_property",
              "Consulta el detalle vigente de una propiedad (Genera y 21Online) por su número (p. ej. 634294) o clave interna (p. ej. GN 14). Obligatorio antes de afirmar precio, disponibilidad o características.",
              obj(Map.of("reference", str("Número de propiedad o clave interna")), List.of("reference"))),
          tool("check_assignment", "Indica si este contacto ya tiene un asesor asignado o una canalización registrada.", obj(Map.of(), List.of())),
          tool(
              "request_commercial_handoff",
              "Solicita canalizar al cliente inmobiliario con un asesor usando las reglas de asignación de la empresa (el sistema elige al asesor, no tú). Úsala cuando la propiedad está identificada, cuando ya sabes qué busca/ofrece, o si pide hablar con alguien. El resultado dice qué ocurrió realmente.",
              obj(
                  Map.of(
                      "intent", Map.of("type", "string", "enum", AssistantPolicy.HANDOFF_INTENTS, "description", "Necesidad inmobiliaria principal."),
                      "reason", str("Motivo breve del contacto para el asesor."),
                      "property_reference", Map.of("type", List.of("string", "null"), "description", "Número de propiedad verificado, o null.")),
                  List.of("intent", "reason", "property_reference"))),
          tool(
              "request_management",
              "Registra un asunto para gerencia/administración: proveedores, colaboraciones, quejas u otros temas que no son de un cliente inmobiliario. Nunca asigna asesor comercial.",
              obj(
                  Map.of(
                      "category", Map.of("type", "string", "enum", List.of("provider", "management", "agent_collaboration", "complaint", "other")),
                      "reason", str(null)),
                  List.of("category", "reason"))),
          tool(
              "request_human",
              "El cliente pide hablar con una persona o la conversación no avanza: registra la solicitud para que alguien del equipo atienda.",
              obj(Map.of("reason", str(null)), List.of("reason"))));

  private static final Map<String, Object> FACT =
      obj(Map.of("value", Map.of("type", List.of("string", "null")), "status", Map.of("type", "string", "enum", List.of("known", "declined", "unknown"))), List.of("value", "status"));

  private static Map<String, Object> factsSchema() {
    Map<String, Object> props = new LinkedHashMap<>();
    for (String key : AssistantPolicy.FACT_KEYS) {
      props.put(key, FACT);
    }
    return obj(props, AssistantPolicy.FACT_KEYS);
  }

  private static final List<String> INTENTS = java.util.Arrays.stream(AssistantPolicy.Intent.values()).map(Enum::name).toList();

  public static final Map<String, Object> OUTPUT_SCHEMA;

  static {
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("reply", str("Mensaje para el cliente por WhatsApp. Vacío solo si no corresponde responder."));
    props.put(
        "show_properties",
        Map.of(
            "type", "array",
            "items", Map.of("type", "string"),
            "description", "Números de propiedad (hasta 3) que el sistema enviará después de reply, cada una con foto, precio, datos y liga. Solo las que devolvió una herramienta en este turno. Vacío si no toca mostrar."));
    props.put("closing", str("Mensaje corto que va DESPUÉS de las fichas, normalmente la pregunta para avanzar. Vacío si show_properties está vacío."));
    props.put("primary_intent", Map.of("type", "string", "enum", INTENTS));
    props.put("secondary_intents", Map.of("type", "array", "items", Map.of("type", "string", "enum", INTENTS)));
    props.put("facts", factsSchema());
    props.put(
        "property_refs",
        Map.of(
            "type", "array",
            "items", Map.of("type", "string"),
            "description", "Números de propiedad por los que el cliente pregunta o que confirmó, SOLO si una herramienta los verificó."));
    props.put("summary", str("Resumen breve y factual de toda la conversación para el asesor (máx. 3 frases)."));
    props.put("asked_clarification", Map.of("type", "boolean"));
    props.put("made_progress", Map.of("type", "boolean"));
    OUTPUT_SCHEMA =
        obj(props, List.of("reply", "show_properties", "closing", "primary_intent", "secondary_intents", "facts", "property_refs", "summary", "asked_clarification", "made_progress"));
  }
}
