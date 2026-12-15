package com.c21genera.contracts.infrastructure;

import com.c21genera.contracts.domain.ContractApprovalEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ContractApprovalEventRepository extends JpaRepository<ContractApprovalEvent, UUID> {

  List<ContractApprovalEvent> findByExpedienteIdOrderByCreatedAtDesc(UUID expedienteId);
}
