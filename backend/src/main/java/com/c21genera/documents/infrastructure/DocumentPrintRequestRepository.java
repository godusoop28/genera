package com.c21genera.documents.infrastructure;

import com.c21genera.documents.domain.DocumentPrintRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DocumentPrintRequestRepository extends JpaRepository<DocumentPrintRequest, UUID> {

  List<DocumentPrintRequest> findByExpedienteIdOrderByRequestedAtDesc(UUID expedienteId);

  boolean existsByDocumentVersionIdAndRequestedByAndStatus(UUID documentVersionId, UUID requestedBy, DocumentPrintRequest.Status status);
}
