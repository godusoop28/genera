package com.c21genera.leads.application;

import com.c21genera.leads.application.AvailabilityService.Snapshot;
import com.c21genera.leads.application.AvailabilityService.Status;
import com.c21genera.leads.domain.AdvisorProfile;
import com.c21genera.leads.AssignmentStatus;
import com.c21genera.leads.domain.CrmProperty;
import com.c21genera.leads.infrastructure.CrmPropertyRepository;
import com.c21genera.leads.infrastructure.LeadRepository;
import com.c21genera.online21.ProspectGateway;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deja en el registro, cada hora, qué tan completos están los vínculos de los que depende asignar bien
 * un lead: asesor ↔ 21Online, turnos, WhatsApp y propiedad ↔ asesor. Solo cantidades, sin datos personales.
 */
@Component
class ConnectionAudit {

  private static final Logger log = LoggerFactory.getLogger(ConnectionAudit.class);
  private static final List<String> ROUTABLE_ROLES = List.of("ADVISOR", "DIRECTOR", "ADMINISTRATOR");

  private final AvailabilityService availability;
  private final CrmPropertyRepository properties;
  private final LeadRepository leads;
  private final ProspectGateway prospects;

  ConnectionAudit(AvailabilityService availability, CrmPropertyRepository properties, LeadRepository leads, ProspectGateway prospects) {
    this.availability = availability;
    this.properties = properties;
    this.leads = leads;
    this.prospects = prospects;
  }

  @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT100S")
  void run() {
    try {
      Snapshot s = availability.snapshot(null);
      List<UUID> staff = s.staff().values().stream().filter(m -> ROUTABLE_ROLES.contains(m.roleCode())).map(m -> m.id()).toList();
      List<AdvisorProfile> receiving =
          staff.stream().map(s.profiles()::get).filter(Objects::nonNull).filter(AdvisorProfile::isReceivesLeads).toList();
      log.info(
          "Vínculos de asesores: {} activos, {} vinculados con 21Online, {} reciben leads; de estos, {} sin turnos en el calendario, {} disponibles ahora, {} sin WhatsApp",
          staff.size(),
          staff.stream().map(s.profiles()::get).filter(p -> p != null && p.getOnline21UserId() != null).count(),
          receiving.size(),
          receiving.stream().filter(p -> availability.state(s, p.getUserId()).status() == Status.NO_CALENDAR).count(),
          receiving.stream().filter(p -> availability.state(s, p.getUserId()).status() == Status.AVAILABLE).count(),
          receiving.stream().filter(p -> p.noticePhone() == null).count());

      List<CrmProperty> onOffer = properties.findByStatus("enPromocion");
      List<UUID> receivingIds = receiving.stream().map(AdvisorProfile::getUserId).toList();
      log.info(
          "Vínculos de propiedades: {} en promoción, {} ligadas a 21Online, {} sin asesor de Genera, {} con asesor que no recibe leads",
          onOffer.size(),
          onOffer.stream().filter(p -> p.getOnline21Id() != null).count(),
          onOffer.stream().filter(p -> p.getAdvisorUserId() == null).count(),
          onOffer.stream().filter(p -> p.getAdvisorUserId() != null && !receivingIds.contains(p.getAdvisorUserId())).count());
      log.info(
          "Vínculos de leads: {} esperando turno de un asesor; envío a 21Online {}",
          leads.countByAssignmentStatusIn(List.of(AssignmentStatus.PENDING_OWNER, AssignmentStatus.PENDING_SCHEDULE)),
          prospects.enabled() ? "encendido" : "apagado");
    } catch (RuntimeException e) {
      log.warn("No se pudieron revisar los vínculos ({})", e.getClass().getSimpleName());
    }
  }
}
