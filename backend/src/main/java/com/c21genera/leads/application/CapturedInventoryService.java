package com.c21genera.leads.application;

import com.c21genera.leads.domain.AdvisorProfile;
import com.c21genera.leads.domain.CrmProperty;
import com.c21genera.leads.infrastructure.AdvisorProfileRepository;
import com.c21genera.leads.infrastructure.CrmPropertyRepository;
import com.c21genera.online21.CapturedInventory;
import com.c21genera.online21.PropertyCatalog.CatalogProperty;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lo que Genera tiene en promoción, con los mismos límites que el catálogo: sin dueño, número exterior ni notas. */
@Service
class CapturedInventoryService implements CapturedInventory {

  private final CrmPropertyRepository properties;
  private final AdvisorProfileRepository profiles;

  CapturedInventoryService(CrmPropertyRepository properties, AdvisorProfileRepository profiles) {
    this.properties = properties;
    this.profiles = profiles;
  }

  @Override
  @Transactional(readOnly = true)
  public List<Captured> onOffer() {
    Map<UUID, Long> advisors = new HashMap<>();
    for (AdvisorProfile p : profiles.findAll()) {
      if (p.getOnline21UserId() != null) {
        advisors.put(p.getUserId(), p.getOnline21UserId());
      }
    }
    return properties.findByStatus("enPromocion").stream().map(p -> new Captured(p.getId(), view(p, advisors.get(p.getAdvisorUserId())))).toList();
  }

  static CatalogProperty view(CrmProperty p, Long advisorOnline21Id) {
    CrmProperty.Data d = p.data();
    boolean rent = "renta".equalsIgnoreCase(d.operation());
    return new CatalogProperty(
        p.getOnline21Id() == null ? 0 : p.getOnline21Id(),
        null,
        null,
        d.headline(),
        d.operation(),
        d.subtype(),
        d.hidePrice() ? null : rent ? d.rentPrice() : d.salePrice(),
        d.currency(),
        d.hideStreet() ? null : d.street(),
        d.neighborhood(),
        d.municipality(),
        d.state(),
        d.bedrooms(),
        d.bathrooms(),
        d.parking(),
        d.landM2(),
        d.builtM2(),
        d.description(),
        advisorOnline21Id,
        null,
        null,
        p.getPhotoUrls().stream().findFirst().orElse(null),
        p.getAdvisorUserId());
  }
}
