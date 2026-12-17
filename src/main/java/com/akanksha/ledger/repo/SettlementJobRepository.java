package com.akanksha.ledger.repo;

import com.akanksha.ledger.domain.SettlementJob;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SettlementJobRepository extends JpaRepository<SettlementJob, Long> {

    Optional<SettlementJob> findByTransferId(UUID transferId);

    /**
     * Claims up to `limit` due jobs, skipping rows another worker holds.
     *
     * SKIP LOCKED is what lets several workers run at once without two of them
     * settling the same transfer: the second worker simply moves on to the next
     * row instead of blocking behind the first.
     */
    @Query(value = """
            select * from settlement_job
            where status = 'QUEUED' and next_attempt_at <= :now
            order by next_attempt_at
            limit :limit
            for update skip locked
            """, nativeQuery = true)
    List<SettlementJob> claimDue(@Param("now") Instant now, @Param("limit") int limit);

    @Query("select count(j) from SettlementJob j where j.status = com.akanksha.ledger.domain.SettlementJob.Status.QUEUED")
    long countQueued();
}
