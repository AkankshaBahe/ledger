package com.akanksha.ledger.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "reconciliation_item")
public class ReconciliationItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "run_id", nullable = false)
    private UUID runId;

    @Column(nullable = false, length = 16)
    private String side;

    private String reference;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    private String detail;

    protected ReconciliationItem() {
    }

    public ReconciliationItem(UUID runId, String side, String reference, long amountMinor, String detail) {
        this.runId = runId;
        this.side = side;
        this.reference = reference;
        this.amountMinor = amountMinor;
        this.detail = detail;
    }

    public Long getId() {
        return id;
    }

    public String getSide() {
        return side;
    }

    public String getReference() {
        return reference;
    }

    public long getAmountMinor() {
        return amountMinor;
    }

    public String getDetail() {
        return detail;
    }
}
