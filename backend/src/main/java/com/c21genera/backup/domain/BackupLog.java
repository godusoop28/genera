package com.c21genera.backup.domain;

import com.c21genera.shared.events.Actor;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Quién generó, descargó o configuró los respaldos, y cuándo. Nunca guarda la contraseña del archivo. */
@Entity
@Table(name = "backup_log")
public class BackupLog {

  @Id private UUID id;
  private UUID backupId;

  @Column(nullable = false, length = 32)
  private String action;

  @Column(length = 1000)
  private String detail;

  private UUID actorUserId;

  @Column(length = 160)
  private String actorName;

  @Column(nullable = false)
  private Instant createdAt;

  protected BackupLog() {}

  public BackupLog(UUID backupId, String action, String detail, Actor actor, Instant now) {
    this.id = UUID.randomUUID();
    this.backupId = backupId;
    this.action = action;
    this.detail = detail != null && detail.length() > 1000 ? detail.substring(0, 1000) : detail;
    this.actorUserId = actor.userId();
    this.actorName = actor.name();
    this.createdAt = now;
  }

  public String getAction() {
    return action;
  }

  public String getDetail() {
    return detail;
  }

  public String getActorName() {
    return actorName;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}
