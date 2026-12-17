package com.akanksha.ledger.repo;

import com.akanksha.ledger.domain.Account;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    /**
     * Locks the accounts for the duration of the transaction.
     *
     * The ORDER BY id is not cosmetic: two transfers in opposite directions lock
     * the same two rows, and without a fixed order they can each hold one lock
     * and wait for the other. Ordering by id makes that deadlock impossible.
     */
    @Query(value = "select * from account where id in (:ids) order by id for update", nativeQuery = true)
    List<Account> lockByIds(@Param("ids") Collection<UUID> ids);

    /** Debits minus credits: positive means the account holds value. */
    @Query(value = """
            select coalesce(sum(case when direction = 'D' then amount_minor else -amount_minor end), 0)
            from posting where account_id = :accountId
            """, nativeQuery = true)
    long balanceMinor(@Param("accountId") UUID accountId);
}
