package com.akanksha.ledger.repo;

import com.akanksha.ledger.domain.Posting;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PostingRepository extends JpaRepository<Posting, Long> {

    List<Posting> findByTransferId(UUID transferId);

    @Query("""
            select p from Posting p
            where p.accountId = :accountId and p.createdAt between :from and :to
            order by p.id
            """)
    List<Posting> findForAccountBetween(
            @Param("accountId") UUID accountId,
            @Param("from") Instant from,
            @Param("to") Instant to);

    @Query(value = """
            select coalesce(sum(case when direction = 'D' then amount_minor else -amount_minor end), 0)
            from posting where account_id = :accountId and created_at between :from and :to
            """, nativeQuery = true)
    long totalForAccountBetween(
            @Param("accountId") UUID accountId,
            @Param("from") Instant from,
            @Param("to") Instant to);

    /** Proves the books balance: for every transfer, debits minus credits must be zero. */
    @Query(value = """
            select count(*) from (
                select transfer_id
                from posting
                group by transfer_id
                having sum(case when direction = 'D' then amount_minor else -amount_minor end) <> 0
            ) unbalanced
            """, nativeQuery = true)
    long countUnbalancedTransfers();
}
