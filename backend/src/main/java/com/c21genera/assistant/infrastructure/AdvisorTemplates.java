package com.c21genera.assistant.infrastructure;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/**
 * Plantillas de aviso al asesor: la misma redacción con la ficha técnica en PDF adjunta y sin ella.
 * Son la única forma de escribirle si no le ha mandado un mensaje al bot en las últimas 24 h.
 * Meta no deja cambiar el texto de una plantilla sin volver a revisarla: si cambia, cambiar el nombre.
 */
final class AdvisorTemplates {

  static final String BODY =
      """
      Hola, {{1}}. Tienes un aviso de CENTURY 21 Genera: {{2}}.

      👤 Cliente: {{3}}
      📱 WhatsApp: {{4}}
      🏠 Propiedad: {{5}}
      💬 Solicitud: {{6}}

      Contacta al cliente lo antes posible y registra el seguimiento en el CRM.""";

  private static final List<String> EXAMPLE =
      List.of("Ana", "Nuevo lead asignado", "Cliente de ejemplo", "+52 777 000 0000", "Casa en Cuernavaca, $2,500,000 MXN", "Busca comprar una casa de 3 recámaras");

  private AdvisorTemplates() {}

  static String withSheet(String name) {
    return name + "_ficha";
  }

  /** headerHandle: archivo de muestra ya subido a Meta; null en la plantilla sin documento. */
  static Map<String, Object> definition(String name, String language, String headerHandle) {
    Map<String, Object> body = Map.of("type", "BODY", "text", BODY, "example", Map.of("body_text", List.of(EXAMPLE)));
    List<Object> components =
        headerHandle == null ? List.of(body) : List.of(Map.of("type", "HEADER", "format", "DOCUMENT", "example", Map.of("header_handle", List.of(headerHandle))), body);
    return Map.of("name", name, "language", language, "category", "UTILITY", "components", components);
  }

  /** PDF de muestra para la revisión de Meta, sin datos reales. */
  static byte[] samplePdf() throws IOException {
    try (PDDocument pdf = new PDDocument()) {
      PDPage page = new PDPage();
      pdf.addPage(page);
      try (PDPageContentStream s = new PDPageContentStream(pdf, page)) {
        s.beginText();
        s.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 16);
        s.newLineAtOffset(60, 700);
        s.showText("Ficha técnica de ejemplo - Casa en Cuernavaca");
        s.endText();
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      pdf.save(out);
      return out.toByteArray();
    }
  }
}
