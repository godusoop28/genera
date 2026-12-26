package com.c21genera.shared.events;

import java.util.List;
import java.util.UUID;

/** Eventos de integración publicados por el módulo leads. */
public final class LeadEvents {

  private LeadEvents() {}

  /**
   * Hay que mandarle al asesor la ficha del lead: quedó asignado (nuevo,
   * reasignado, manual o al salir de pendiente), se reenvió desde el panel o
   * su cliente volvió a escribir con algo nuevo. advisorWhatsapp viene del
   * perfil de ruteo (puede ser null). notice: ficha completa para texto libre;
   * templateParams: los seis datos de la plantilla de aviso, en orden (asesor, motivo, cliente,
   * teléfono, propiedad y solicitud).
   */
  public record LeadAssigned(UUID leadId, UUID advisorUserId, String advisorName, String advisorWhatsapp, String notice, Long propertyOnline21Id, List<String> templateParams) {}
}
