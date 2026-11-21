package com.c21genera.leads.infrastructure;

import com.c21genera.leads.domain.ExpedienteListingLink;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExpedienteListingLinkRepository extends JpaRepository<ExpedienteListingLink, UUID> {

  Optional<ExpedienteListingLink> findByExpedienteId(UUID expedienteId);

  List<ExpedienteListingLink> findByCrmPropertyId(UUID crmPropertyId);
}
