package com.akanksha.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.akanksha.ledger.domain.Account;
import com.akanksha.ledger.domain.AccountKind;
import com.akanksha.ledger.domain.SettlementJob;
import com.akanksha.ledger.domain.Transfer;
import com.akanksha.ledger.domain.TransferStatus;
import com.akanksha.ledger.repo.AccountRepository;
import com.akanksha.ledger.repo.SettlementJobRepository;
import com.akanksha.ledger.repo.TransferRepository;
import com.akanksha.ledger.service.TransferService;
import com.akanksha.ledger.worker.SettlementGateway;
import com.akanksha.ledger.worker.SettlementWorker;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

class SettlementTest extends PostgresTestBase {

    /** A gateway the test drives: fail a fixed number of times, then succeed. */
    static class ScriptedGateway implements SettlementGateway {
        final AtomicInteger calls = new AtomicInteger();
        volatile int failuresRemaining = 0;

        @Override
        public void settle(Transfer transfer) {
            calls.incrementAndGet();
            if (failuresRemaining > 0) {
                failuresRemaining--;
                throw new SettlementFailed("provider timed out");
            }
        }
    }

    @TestConfiguration
    static class GatewayConfig {
        @Bean
        @Primary
        ScriptedGateway scriptedGateway() {
            return new ScriptedGateway();
        }
    }

    @Autowired
    private ScriptedGateway gateway;

    @Autowired
    private TransferService transfers;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private TransferRepository transferRepository;

    @Autowired
    private SettlementJobRepository jobs;

    @Autowired
    private SettlementWorker worker;

    @BeforeEach
    void reset() {
        gateway.failuresRemaining = 0;
        gateway.calls.set(0);
    }

    private Transfer newTransfer() {
        Account opening = accounts.save(new Account("opening " + UUID.randomUUID(), AccountKind.ASSET, "INR", true));
        Account wallet = accounts.save(new Account("wallet " + UUID.randomUUID(), AccountKind.ASSET, "INR", false));
        return transfers.transfer("settle-" + UUID.randomUUID(),
                new TransferService.Command(opening.getId(), wallet.getId(), 10_000, "INR")).transfer();
    }

    @Test
    void aQueuedTransferIsSettledByTheWorker() {
        Transfer transfer = newTransfer();
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.PENDING);

        worker.poll();

        Transfer reloaded = transferRepository.findById(transfer.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(TransferStatus.SETTLED);
        assertThat(reloaded.getSettledAt()).isNotNull();
        assertThat(jobs.findByTransferId(transfer.getId()).orElseThrow().getStatus())
                .isEqualTo(SettlementJob.Status.DONE);
    }

    @Test
    void aFailingSettlementIsRetriedAndThenSucceeds() {
        Transfer transfer = newTransfer();
        gateway.failuresRemaining = 2;

        SettlementJob job = jobs.findByTransferId(transfer.getId()).orElseThrow();
        worker.process(job);
        assertThat(jobs.findByTransferId(transfer.getId()).orElseThrow().getAttempts()).isEqualTo(1);
        assertThat(transferRepository.findById(transfer.getId()).orElseThrow().getStatus())
                .isEqualTo(TransferStatus.PENDING);

        worker.process(jobs.findByTransferId(transfer.getId()).orElseThrow());
        worker.process(jobs.findByTransferId(transfer.getId()).orElseThrow());

        assertThat(transferRepository.findById(transfer.getId()).orElseThrow().getStatus())
                .isEqualTo(TransferStatus.SETTLED);
        assertThat(gateway.calls.get()).isEqualTo(3);
    }

    @Test
    void aSettlementThatKeepsFailingEndsInTheDeadLetterQueue() {
        Transfer transfer = newTransfer();
        gateway.failuresRemaining = 99;

        for (int attempt = 0; attempt < 5; attempt++) {
            worker.process(jobs.findByTransferId(transfer.getId()).orElseThrow());
        }

        SettlementJob job = jobs.findByTransferId(transfer.getId()).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(SettlementJob.Status.DEAD);
        assertThat(job.getLastError()).contains("timed out");
        Transfer failed = transferRepository.findById(transfer.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(failed.getFailureReason()).contains("timed out");
    }
}
