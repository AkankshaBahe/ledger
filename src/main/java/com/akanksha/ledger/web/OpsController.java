package com.akanksha.ledger.web;

import com.akanksha.ledger.domain.TransferStatus;
import com.akanksha.ledger.repo.PostingRepository;
import com.akanksha.ledger.repo.SettlementJobRepository;
import com.akanksha.ledger.repo.TransferRepository;
import com.akanksha.ledger.service.IdempotencyCache;
import com.akanksha.ledger.service.RateLimiter;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class OpsController {

    private final TransferRepository transfers;
    private final SettlementJobRepository jobs;
    private final PostingRepository postings;
    private final JdbcTemplate jdbc;
    private final IdempotencyCache cache;
    private final RateLimiter rateLimiter;

    public OpsController(
            TransferRepository transfers,
            SettlementJobRepository jobs,
            PostingRepository postings,
            JdbcTemplate jdbc,
            IdempotencyCache cache,
            RateLimiter rateLimiter) {
        this.cache = cache;
        this.rateLimiter = rateLimiter;
        this.transfers = transfers;
        this.jobs = jobs;
        this.postings = postings;
        this.jdbc = jdbc;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("database", databaseReachable() ? "up" : "down");
        body.put("unbalancedTransfers", postings.countUnbalancedTransfers());
        body.put("queuedSettlements", jobs.countQueued());
        body.put("idempotencyCache", cache.mode());
        body.put("rateLimiter", rateLimiter.mode());
        return body;
    }

    @GetMapping("/ops/summary")
    public Map<String, Object> summary() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("transfersTotal", transfers.count());
        body.put("transfersPending", transfers.countByStatus(TransferStatus.PENDING));
        body.put("transfersSettled", transfers.countByStatus(TransferStatus.SETTLED));
        body.put("transfersFailed", transfers.countByStatus(TransferStatus.FAILED));
        body.put("settlementsQueued", jobs.countQueued());
        body.put("unbalancedTransfers", postings.countUnbalancedTransfers());
        return body;
    }

    private boolean databaseReachable() {
        try {
            jdbc.queryForObject("select 1", Integer.class);
            return true;
        } catch (RuntimeException unreachable) {
            return false;
        }
    }
}
