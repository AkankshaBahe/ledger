package com.akanksha.ledger.worker;

import com.akanksha.ledger.domain.SettlementJob;
import com.akanksha.ledger.domain.Transfer;
import com.akanksha.ledger.repo.SettlementJobRepository;
import com.akanksha.ledger.repo.TransferRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Drains the settlement outbox.
 *
 * Each poll claims due jobs with SELECT ... FOR UPDATE SKIP LOCKED, so several
 * workers can run at once: a job claimed by one worker is invisible to the
 * others instead of being processed twice. Failures back off exponentially and
 * become DEAD after the configured number of attempts, which is the difference
 * between a retry policy and an infinite loop.
 */
@Component
public class SettlementWorker {

    private static final Logger log = LoggerFactory.getLogger(SettlementWorker.class);

    private final SettlementJobRepository jobs;
    private final TransferRepository transfers;
    private final SettlementGateway gateway;
    private final MeterRegistry meter;
    private final int batchSize;
    private final int maxAttempts;

    public SettlementWorker(
            SettlementJobRepository jobs,
            TransferRepository transfers,
            SettlementGateway gateway,
            MeterRegistry meter,
            @Value("${ledger.settlement.batch-size:25}") int batchSize,
            @Value("${ledger.settlement.max-attempts:5}") int maxAttempts) {
        this.jobs = jobs;
        this.transfers = transfers;
        this.gateway = gateway;
        this.meter = meter;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
    }

    @Scheduled(fixedDelayString = "${ledger.settlement.poll-interval-ms:500}")
    @Transactional
    public void poll() {
        List<SettlementJob> due = jobs.claimDue(Instant.now(), batchSize);
        for (SettlementJob job : due) {
            process(job);
        }
    }

    /** One job, isolated so a single failure cannot roll back the whole batch. */
    @Transactional
    public void process(SettlementJob job) {
        Transfer transfer = transfers.findById(job.getTransferId()).orElse(null);
        if (transfer == null) {
            job.dead("transfer disappeared");
            jobs.save(job);
            return;
        }
        try {
            gateway.settle(transfer);
            transfer.markSettled();
            transfers.save(transfer);
            job.completed();
            jobs.save(job);
            meter.counter("ledger.settlement", "result", "settled").increment();
            meter.timer("ledger.settlement.latency")
                    .record(Duration.between(transfer.getCreatedAt(), Instant.now()));
        } catch (RuntimeException failure) {
            if (job.getAttempts() + 1 >= maxAttempts) {
                job.dead(failure.getMessage());
                transfer.markFailed(failure.getMessage());
                transfers.save(transfer);
                meter.counter("ledger.settlement", "result", "dead").increment();
                log.warn("transfer {} dead after {} attempts: {}", transfer.getId(), job.getAttempts() + 1,
                        failure.getMessage());
            } else {
                Duration backoff = Duration.ofMillis(200L * (1L << job.getAttempts()));
                job.retryLater(failure.getMessage(), Instant.now().plus(backoff));
                meter.counter("ledger.settlement", "result", "retry").increment();
            }
            jobs.save(job);
        }
    }
}
