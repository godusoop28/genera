package com.c21genera.contracts.infrastructure;

import com.c21genera.contracts.domain.ApprovalKind;
import com.c21genera.contracts.domain.ContractApprover;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ContractApproverRepository extends JpaRepository<ContractApprover, ApprovalKind> {}
