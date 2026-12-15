package com.c21genera.backup.infrastructure;

import com.c21genera.backup.domain.BackupRun;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BackupRunRepository extends JpaRepository<BackupRun, UUID> {

  List<BackupRun> findTop10ByOrderByRequestedAtDesc();

  List<BackupRun> findByStatusIn(Collection<BackupRun.Status> statuses);

  Optional<BackupRun> findFirstBySavedAtNotNullOrderBySavedAtDesc();
}
