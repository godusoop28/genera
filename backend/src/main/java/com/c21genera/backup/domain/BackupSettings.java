package com.c21genera.backup.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/** Cada cuánto se recuerda hacer el respaldo y a quién. */
@Entity
@Table(name = "backup_settings")
public class BackupSettings {

  public enum Frequency {
    MONTHLY,
    WEEKLY
  }

  public static final short ID = 1;

  @Id private Short id;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private Frequency frequency;

  /** null = todos los administradores. */
  private UUID responsibleUserId;

  @Column(length = 160)
  private String responsibleName;

  protected BackupSettings() {}

  public void change(Frequency frequency, UUID responsibleUserId, String responsibleName) {
    this.frequency = frequency;
    this.responsibleUserId = responsibleUserId;
    this.responsibleName = responsibleName;
  }

  public Frequency getFrequency() {
    return frequency;
  }

  public UUID getResponsibleUserId() {
    return responsibleUserId;
  }

  public String getResponsibleName() {
    return responsibleName;
  }
}
