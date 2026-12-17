package com.akanksha.ledger.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "settlement_job")
public class SettlementJob {

    public enum Status {
        QUEUED,
        DONE,
        DEAD
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "transfer_id", nullable = false, unique = true)
    private UUID transferId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.QUEUED;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt = Instant.now();

    @Column(name = "last_error")
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected SettlementJob() {
    }

    public SettlementJob(UUID transferId) {
        this.transferId = transferId;
    }

    public void completed() {
        this.status = Status.DONE;
        this.updatedAt = Instant.now();
    }

    public void retryLater(String error, Instant nextAttempt) {
        this.attempts += 1;
        this.lastError = error;
        this.nextAttemptAt = nextAttempt;
        this.updatedAt = Instant.now();
    }

    public void dead(String error) {
        this.status = Status.DEAD;
        this.attempts += 1;
        this.lastError = error;
        this.updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public UUID getTransferId() {
        return transferId;
    }

    public Status getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public String getLastError() {
        return lastError;
    }
}
