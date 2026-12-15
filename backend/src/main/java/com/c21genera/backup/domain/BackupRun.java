package com.c21genera.backup.domain;

import com.c21genera.shared.events.Actor;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Un intento de respaldo completo (Control de Cambios #58). */
@Entity
@Table(name = "backup_run")
public class BackupRun {

  public enum Status {
    RUNNING,
    /** Generado y comprobado, pero todavía nadie lo guardó: aún no es un respaldo exitoso. */
    READY,
    SAVED,
    FAILED,
    /** Se borró del servidor sin que nadie lo guardara. */
    EXPIRED
  }

  @Id private UUID id;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private Status status;

  private UUID requestedByUserId;

  @Column(length = 160)
  private String requestedByName;

  @Column(nullable = false)
  private Instant requestedAt;

  private Instant completedAt;
  private Instant savedAt;
  private Long sizeBytes;

  @Column(length = 64)
  private String sha256;

  private Integer tableCount;
  private Long rowCount;
  private Integer fileCount;
  private Integer missingCount;
  private String missingFiles;

  @Column(length = 1000)
  private String error;

  protected BackupRun() {}

  public BackupRun(Actor actor, Instant now) {
    this.id = UUID.randomUUID();
    this.status = Status.RUNNING;
    this.requestedByUserId = actor.userId();
    this.requestedByName = actor.name();
    this.requestedAt = now;
  }

  public void ready(long sizeBytes, String sha256, int tables, long rows, int files, List<String> missing, Instant now) {
    this.status = Status.READY;
    this.sizeBytes = sizeBytes;
    this.sha256 = sha256;
    this.tableCount = tables;
    this.rowCount = rows;
    this.fileCount = files;
    this.missingCount = missing.size();
    this.missingFiles = missing.isEmpty() ? null : String.join("\n", missing);
    this.completedAt = now;
  }

  public void saved(Instant now) {
    this.status = Status.SAVED;
    if (savedAt == null) {
      this.savedAt = now;
    }
  }

  public void failed(String reason, Instant now) {
    this.status = Status.FAILED;
    this.error = reason.length() > 1000 ? reason.substring(0, 1000) : reason;
    this.completedAt = now;
  }

  public void expired() {
    this.status = Status.EXPIRED;
  }

  public UUID getId() {
    return id;
  }

  public Status getStatus() {
    return status;
  }

  public String getRequestedByName() {
    return requestedByName;
  }

  public Instant getRequestedAt() {
    return requestedAt;
  }

  public Instant getCompletedAt() {
    return completedAt;
  }

  public Instant getSavedAt() {
    return savedAt;
  }

  public Long getSizeBytes() {
    return sizeBytes;
  }

  public String getSha256() {
    return sha256;
  }

  public Integer getTableCount() {
    return tableCount;
  }

  public Long getRowCount() {
    return rowCount;
  }

  public Integer getFileCount() {
    return fileCount;
  }

  public Integer getMissingCount() {
    return missingCount;
  }

  public String getError() {
    return error;
  }
}
