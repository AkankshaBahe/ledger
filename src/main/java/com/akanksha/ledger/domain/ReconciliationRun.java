package com.akanksha.ledger.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "reconciliation_run")
public class ReconciliationRun {

    @Id
    private UUID id;

    @Column(name = "statement_name", nullable = false)
    private String statementName;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false)
    private int matched;

    @Column(name = "missing_in_ledger", nullable = false)
    private int missingInLedger;

    @Column(name = "missing_in_statement", nullable = false)
    private int missingInStatement;

    @Column(name = "ledger_total_minor", nullable = false)
    private long ledgerTotalMinor;

    @Column(name = "statement_total_minor", nullable = false)
    private long statementTotalMinor;

    protected ReconciliationRun() {
    }

    public ReconciliationRun(
            String statementName,
            int matched,
            int missingInLedger,
            int missingInStatement,
            long ledgerTotalMinor,
            long statementTotalMinor) {
        this.id = UUID.randomUUID();
        this.statementName = statementName;
        this.matched = matched;
        this.missingInLedger = missingInLedger;
        this.missingInStatement = missingInStatement;
        this.ledgerTotalMinor = ledgerTotalMinor;
        this.statementTotalMinor = statementTotalMinor;
    }

    public UUID getId() {
        return id;
    }

    public String getStatementName() {
        return statementName;
    }

    public int getMatched() {
        return matched;
    }

    public int getMissingInLedger() {
        return missingInLedger;
    }

    public int getMissingInStatement() {
        return missingInStatement;
    }

    public long getLedgerTotalMinor() {
        return ledgerTotalMinor;
    }

    public long getStatementTotalMinor() {
        return statementTotalMinor;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
