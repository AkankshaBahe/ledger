package com.akanksha.ledger.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "account")
public class Account {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AccountKind kind;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "overdraft_allowed", nullable = false)
    private boolean overdraftAllowed;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected Account() {
    }

    public Account(String name, AccountKind kind, String currency, boolean overdraftAllowed) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.kind = kind;
        this.currency = currency;
        this.overdraftAllowed = overdraftAllowed;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public AccountKind getKind() {
        return kind;
    }

    public String getCurrency() {
        return currency;
    }

    public boolean isOverdraftAllowed() {
        return overdraftAllowed;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
