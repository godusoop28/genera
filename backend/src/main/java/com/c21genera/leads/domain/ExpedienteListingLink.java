package com.c21genera.leads.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Control de Cambios #54: vínculo entre un expediente y su propiedad del CRM (la publicación de
 * Century 21 en 21Online). Guarda quién y cuándo lo hizo; el tipo de captación sale de la
 * publicación y, si no se puede comprobar ahí, de una verificación manual registrada aquí.
 */
@Entity
@Table(name = "expediente_listing_link")
public class ExpedienteListingLink {

  public static final String EXCLUSIVA = "EXCLUSIVA";
  public static final String OPCION = "OPCION";

  @Id
  private UUID id;

  @Column(nullable = false, unique = true)
  private UUID expedienteId;

  @Column(name = "crm_property_id", nullable = false)
  private UUID crmPropertyId;

  private String publicationUrl;

  private String verifiedCaptationType;

  private String verifiedByName;

  private Instant verifiedAt;

  private UUID linkedByUserId;

  private String linkedByName;

  @Column(nullable = false)
  private Instant linkedAt;

  @Column(nullable = false)
  private Instant updatedAt;

  protected ExpedienteListingLink() {}

  public ExpedienteListingLink(UUID expedienteId, UUID crmPropertyId, String publicationUrl, UUID userId, String userName, Instant now) {
    this.id = UUID.randomUUID();
    this.expedienteId = expedienteId;
    this.crmPropertyId = crmPropertyId;
    this.publicationUrl = blankToNull(publicationUrl);
    this.linkedByUserId = userId;
    this.linkedByName = userName;
    this.linkedAt = now;
    this.updatedAt = now;
  }

  /** Cambia la propiedad vinculada: es un vínculo nuevo (responsable y fecha nuevos, sin verificación previa). */
  public void relink(UUID crmPropertyId, String publicationUrl, UUID userId, String userName, Instant now) {
    if (!crmPropertyId.equals(this.crmPropertyId)) {
      this.verifiedCaptationType = null;
      this.verifiedByName = null;
      this.verifiedAt = null;
      this.linkedByUserId = userId;
      this.linkedByName = userName;
      this.linkedAt = now;
    }
    this.crmPropertyId = crmPropertyId;
    this.publicationUrl = blankToNull(publicationUrl);
    this.updatedAt = now;
  }

  /** captationType null = se quita la verificación manual (vuelve a "pendiente de verificar" si 21Online no lo trae). */
  public void verify(String captationType, String userName, Instant now) {
    this.verifiedCaptationType = captationType;
    this.verifiedByName = captationType == null ? null : userName;
    this.verifiedAt = captationType == null ? null : now;
    this.updatedAt = now;
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }

  public UUID getId() {
    return id;
  }

  public UUID getExpedienteId() {
    return expedienteId;
  }

  public UUID getCrmPropertyId() {
    return crmPropertyId;
  }

  public String getPublicationUrl() {
    return publicationUrl;
  }

  public String getVerifiedCaptationType() {
    return verifiedCaptationType;
  }

  public String getVerifiedByName() {
    return verifiedByName;
  }

  public Instant getVerifiedAt() {
    return verifiedAt;
  }

  public UUID getLinkedByUserId() {
    return linkedByUserId;
  }

  public String getLinkedByName() {
    return linkedByName;
  }

  public Instant getLinkedAt() {
    return linkedAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }
}
