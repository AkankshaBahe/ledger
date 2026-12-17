package com.akanksha.ledger.repo;

import com.akanksha.ledger.domain.Transfer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {

    Optional<Transfer> findByIdempotencyKey(String idempotencyKey);

    List<Transfer> findBySourceAccountIdOrDestinationAccountIdOrderByCreatedAtDesc(
            UUID sourceAccountId, UUID destinationAccountId, Pageable pageable);

    long countByStatus(com.akanksha.ledger.domain.TransferStatus status);
}
