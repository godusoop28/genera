package com.c21genera.backup.infrastructure;

import com.c21genera.backup.domain.BackupLog;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BackupLogRepository extends JpaRepository<BackupLog, UUID> {

  List<BackupLog> findTop30ByOrderByCreatedAtDesc();
}
