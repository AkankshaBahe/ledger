package com.akanksha.ledger.repo;

import com.akanksha.ledger.domain.ReconciliationRun;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReconciliationRepository extends JpaRepository<ReconciliationRun, UUID> {
}
