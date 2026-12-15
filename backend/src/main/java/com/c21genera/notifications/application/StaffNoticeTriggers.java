package com.c21genera.notifications.application;

import com.c21genera.expedientes.ExpedienteLifecycleApi;
import com.c21genera.notifications.StaffAlerts;
import com.c21genera.shared.events.DocumentEvents.DocumentPrintRequestDecided;
import com.c21genera.shared.events.DocumentEvents.DocumentPrintRequested;
import java.util.Set;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Avisos internos (campana y correo) de las solicitudes de impresión (Control de Cambios #55). */
@Component
class StaffNoticeTriggers {

  private final StaffAlerts alerts;
  private final ExpedienteLifecycleApi expedientes;

  StaffNoticeTriggers(StaffAlerts alerts, ExpedienteLifecycleApi expedientes) {
    this.alerts = alerts;
    this.expedientes = expedientes;
  }

  @ApplicationModuleListener
  void on(DocumentPrintRequested event) {
    String folio = expedientes.getSummary(event.expedienteId()).folio();
    alerts.notifyRoles(
        Set.of("ADMINISTRATOR", "DIRECTOR"),
        "PRINT_REQUEST",
        "Solicitud de impresión: " + event.documentName() + " (" + folio + ")",
        event.actor().name() + " pide que el administrador imprima «" + event.documentName() + "» del expediente " + folio + "."
            + (event.note() == null ? "" : " Nota: " + event.note()),
        link(event.expedienteId()),
        "print-request-" + event.requestId(),
        true);
  }

  @ApplicationModuleListener
  void on(DocumentPrintRequestDecided event) {
    String folio = expedientes.getSummary(event.expedienteId()).folio();
    String note = event.note() == null ? "" : " Nota: " + event.note();
    alerts.notifyUser(
        event.requestedBy(),
        "PRINT_REQUEST",
        (event.authorized() ? "Impresión autorizada: " : "Impresión no autorizada: ") + event.documentName() + " (" + folio + ")",
        event.authorized()
            ? event.actor().name() + " autorizó que el administrador imprima «" + event.documentName() + "»." + note
            : event.actor().name() + " no autorizó la impresión de «" + event.documentName() + "»." + note,
        link(event.expedienteId()),
        "print-decision-" + event.requestId(),
        false);
    // Si la autorizó un directivo, quien imprime es el administrador: hay que avisarle.
    if (event.authorized() && !"ADMINISTRATOR".equals(event.actor().role())) {
      alerts.notifyRoles(
          Set.of("ADMINISTRATOR"),
          "PRINT_REQUEST",
          "Por imprimir: " + event.documentName() + " (" + folio + ")",
          event.actor().name() + " autorizó la solicitud. Abre el documento en el visor e imprímelo." + note,
          link(event.expedienteId()),
          "print-todo-" + event.requestId(),
          true);
    }
  }

  private static String link(java.util.UUID expedienteId) {
    return "/expedientes/" + expedienteId;
  }
}
