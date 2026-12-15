package com.c21genera.consultations.infrastructure;

import com.c21genera.consultations.domain.ConsultationMessage;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConsultationMessageRepository extends JpaRepository<ConsultationMessage, UUID> {

  List<ConsultationMessage> findByExpedienteIdAndUserIdOrderByCreatedAtAsc(UUID expedienteId, UUID userId);

  List<ConsultationMessage> findByStatusIn(Collection<ConsultationMessage.Status> statuses);
}
