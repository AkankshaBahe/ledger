package com.akanksha.ledger.worker;

import com.akanksha.ledger.domain.Transfer;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Settles a transfer, and sometimes fails on purpose.
 *
 * Real settlement calls time out. A demo where everything succeeds teaches
 * nothing, so this one fails at a configurable rate, which is what makes the
 * retry path and the dead-letter queue observable in the live demo. Set
 * SETTLEMENT_FAILURE_RATE=0 for a clean run.
 */
@Component
public class FlakySettlementGateway implements SettlementGateway {

    private final double failureRate;

    public FlakySettlementGateway(@Value("${ledger.settlement.failure-rate:0.05}") double failureRate) {
        this.failureRate = failureRate;
    }

    @Override
    public void settle(Transfer transfer) {
        if (failureRate > 0 && ThreadLocalRandom.current().nextDouble() < failureRate) {
            throw new SettlementFailed("settlement provider timed out");
        }
    }
}
