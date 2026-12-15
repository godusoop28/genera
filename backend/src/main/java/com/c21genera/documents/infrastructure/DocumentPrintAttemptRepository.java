package com.c21genera.documents.infrastructure;

import com.c21genera.documents.domain.DocumentPrintAttempt;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DocumentPrintAttemptRepository extends JpaRepository<DocumentPrintAttempt, UUID> {}
