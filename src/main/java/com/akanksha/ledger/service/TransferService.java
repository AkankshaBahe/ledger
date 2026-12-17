package com.akanksha.ledger.service;

import com.akanksha.ledger.domain.Account;
import com.akanksha.ledger.domain.AccountKind;
import com.akanksha.ledger.domain.Posting;
import com.akanksha.ledger.domain.SettlementJob;
import com.akanksha.ledger.domain.Transfer;
import com.akanksha.ledger.repo.AccountRepository;
import com.akanksha.ledger.repo.PostingRepository;
import com.akanksha.ledger.repo.SettlementJobRepository;
import com.akanksha.ledger.repo.TransferRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves money between two accounts, exactly once per idempotency key.
 *
 * The rules that matter:
 * <ul>
 *   <li>a transfer writes exactly two postings, one credit and one debit, for
 *       the same amount, so the books always balance;</li>
 *   <li>both accounts are locked in id order before anything is read or
 *       written, so two transfers cannot both see enough money;</li>
 *   <li>the idempotency key is unique in the database, so a retry returns the
 *       original transfer instead of moving money twice;</li>
 *   <li>the settlement job is written in the same transaction as the transfer,
 *       so there is no window where a transfer exists without being queued.</li>
 * </ul>
 */
@Service
public class TransferService {

    public record Command(UUID sourceAccountId, UUID destinationAccountId, long amountMinor, String currency) {
    }

    public record Outcome(Transfer transfer, boolean replayed) {
    }

    private final AccountRepository accounts;
    private final TransferRepository transfers;
    private final PostingRepository postings;
    private final SettlementJobRepository settlementJobs;
    private final IdempotencyCache cache;
    private final MeterRegistry meter;

    public TransferService(
            AccountRepository accounts,
            TransferRepository transfers,
            PostingRepository postings,
            SettlementJobRepository settlementJobs,
            IdempotencyCache cache,
            MeterRegistry meter) {
        this.accounts = accounts;
        this.transfers = transfers;
        this.postings = postings;
        this.settlementJobs = settlementJobs;
        this.cache = cache;
        this.meter = meter;
    }

    @Transactional
    public Outcome transfer(String idempotencyKey, Command command) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "invalid_idempotency_key",
                    "An Idempotency-Key header of 1 to 128 characters is required");
        }
        String fingerprint = fingerprint(command);

        // Fast path: the cache answers a repeat without touching the database.
        Optional<String> cached = cache.lookup(idempotencyKey);
        if (cached.isPresent()) {
            Optional<Transfer> remembered = transfers.findById(UUID.fromString(cached.get()));
            if (remembered.isPresent()) {
                return replay(remembered.get(), fingerprint);
            }
        }

        Optional<Transfer> existing = transfers.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), fingerprint);
        }

        validate(command);

        // Lock both rows in a fixed order, then re-check the balance under the lock.
        List<Account> locked = accounts.lockByIds(List.of(command.sourceAccountId(), command.destinationAccountId()));
        Account source = pick(locked, command.sourceAccountId());
        Account destination = pick(locked, command.destinationAccountId());

        if (!source.getCurrency().equals(command.currency())
                || !destination.getCurrency().equals(command.currency())) {
            throw new LedgerException(HttpStatus.UNPROCESSABLE_ENTITY, "currency_mismatch",
                    "Both accounts must be in " + command.currency());
        }
        if (source.getKind() != AccountKind.ASSET) {
            throw new LedgerException(HttpStatus.UNPROCESSABLE_ENTITY, "source_not_an_asset",
                    "Only asset accounts can send money");
        }
        long balance = accounts.balanceMinor(source.getId());
        if (!source.isOverdraftAllowed() && balance < command.amountMinor()) {
            meter.counter("ledger.transfers", "result", "insufficient_funds").increment();
            throw new LedgerException(HttpStatus.UNPROCESSABLE_ENTITY, "insufficient_funds",
                    "Account has " + balance + " minor units, transfer needs " + command.amountMinor());
        }

        Transfer transfer = transfers.save(new Transfer(
                idempotencyKey, fingerprint, source.getId(), destination.getId(),
                command.amountMinor(), command.currency()));

        // Credit the source (an asset falls), debit the destination (an asset rises).
        postings.save(new Posting(transfer.getId(), source.getId(), "C", command.amountMinor()));
        postings.save(new Posting(transfer.getId(), destination.getId(), "D", command.amountMinor()));

        settlementJobs.save(new SettlementJob(transfer.getId()));

        cache.remember(idempotencyKey, transfer.getId().toString());
        meter.counter("ledger.transfers", "result", "accepted").increment();
        meter.counter("ledger.amount_minor_total").increment(command.amountMinor());
        return new Outcome(transfer, false);
    }

    /** Reads back an existing transfer for a repeated key, refusing a reused key with a new body. */
    @Transactional(readOnly = true)
    public Outcome replay(String idempotencyKey, Command command) {
        Transfer transfer = transfers.findByIdempotencyKey(idempotencyKey)
                .orElseThrow(() -> new LedgerException(HttpStatus.CONFLICT, "idempotency_race",
                        "The transfer could not be read back after a concurrent request"));
        return replay(transfer, fingerprint(command));
    }

    private Outcome replay(Transfer transfer, String fingerprint) {
        if (!transfer.getRequestFingerprint().equals(fingerprint)) {
            meter.counter("ledger.transfers", "result", "key_reused").increment();
            throw new LedgerException(HttpStatus.CONFLICT, "idempotency_key_reused",
                    "That Idempotency-Key was already used with a different request");
        }
        meter.counter("ledger.transfers", "result", "replayed").increment();
        return new Outcome(transfer, true);
    }

    private void validate(Command command) {
        if (command.amountMinor() <= 0) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "invalid_amount", "Amount must be positive");
        }
        if (command.sourceAccountId().equals(command.destinationAccountId())) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "same_account",
                    "Source and destination must be different accounts");
        }
    }

    private Account pick(List<Account> locked, UUID id) {
        return locked.stream()
                .filter(account -> account.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new LedgerException(HttpStatus.NOT_FOUND, "account_not_found",
                        "No account " + id));
    }

    /** A stable hash of the request body, so the same key with a different body is detectable. */
    static String fingerprint(Command command) {
        String material = command.sourceAccountId() + "|" + command.destinationAccountId() + "|"
                + command.amountMinor() + "|" + command.currency();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(material.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
