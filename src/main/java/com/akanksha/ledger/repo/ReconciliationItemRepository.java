package com.akanksha.ledger.repo;

import com.akanksha.ledger.domain.ReconciliationItem;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReconciliationItemRepository extends JpaRepository<ReconciliationItem, Long> {

    List<ReconciliationItem> findByRunId(UUID runId);
}
