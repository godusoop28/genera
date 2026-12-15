package com.c21genera.backup.infrastructure;

import com.c21genera.backup.domain.BackupSettings;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BackupSettingsRepository extends JpaRepository<BackupSettings, Short> {}
