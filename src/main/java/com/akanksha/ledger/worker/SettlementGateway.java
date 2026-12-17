package com.akanksha.ledger.worker;

import com.akanksha.ledger.domain.Transfer;

/** The outside world the settlement worker talks to. Stubbed in tests. */
public interface SettlementGateway {

    class SettlementFailed extends RuntimeException {
        public SettlementFailed(String message) {
            super(message);
        }
    }

    void settle(Transfer transfer);
}
