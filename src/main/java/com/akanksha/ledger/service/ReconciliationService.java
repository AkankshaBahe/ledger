package com.akanksha.ledger.service;

import com.akanksha.ledger.domain.Posting;
import com.akanksha.ledger.domain.ReconciliationItem;
import com.akanksha.ledger.domain.ReconciliationRun;
import com.akanksha.ledger.repo.PostingRepository;
import com.akanksha.ledger.repo.ReconciliationItemRepository;
import com.akanksha.ledger.repo.ReconciliationRepository;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Compares an uploaded bank statement with the ledger.
 *
 * A statement line matches a ledger posting when the amount is the same and the
 * reference names the transfer (the full id or its first eight characters).
 * Whatever is left on either side is reported, because the point of
 * reconciliation is not a pass or fail: it is the list of what does not agree.
 */
@Service
public class ReconciliationService {

    public record StatementLine(LocalDate date, String reference, long amountMinor) {
    }

    public record Report(
            UUID runId,
            String statementName,
            int matched,
            int missingInLedger,
            int missingInStatement,
            long ledgerTotalMinor,
            long statementTotalMinor,
            List<ReconciliationItem> items) {
    }

    private final PostingRepository postings;
    private final ReconciliationRepository runs;
    private final ReconciliationItemRepository items;

    public ReconciliationService(
            PostingRepository postings, ReconciliationRepository runs, ReconciliationItemRepository items) {
        this.postings = postings;
        this.runs = runs;
        this.items = items;
    }

    @Transactional
    public Report reconcile(UUID accountId, String statementName, String csv) {
        List<StatementLine> lines = parse(csv);
        if (lines.isEmpty()) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "empty_statement",
                    "The statement had no rows. Expected: date,reference,amount_minor");
        }
        LocalDate from = lines.stream().map(StatementLine::date).min(LocalDate::compareTo).orElseThrow();
        LocalDate to = lines.stream().map(StatementLine::date).max(LocalDate::compareTo).orElseThrow();
        Instant fromInstant = from.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant toInstant = to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);

        List<Posting> ledger = postings.findForAccountBetween(accountId, fromInstant, toInstant).stream()
                .filter(posting -> "D".equals(posting.getDirection()))
                .toList();

        Set<Long> used = new HashSet<>();
        List<ReconciliationItem> unmatched = new ArrayList<>();
        int matched = 0;
        long statementTotal = 0;

        for (StatementLine line : lines) {
            statementTotal += line.amountMinor();
            Posting match = null;
            for (Posting posting : ledger) {
                if (used.contains(posting.getId()) || posting.getAmountMinor() != line.amountMinor()) {
                    continue;
                }
                String transferId = posting.getTransferId().toString();
                String reference = line.reference() == null ? "" : line.reference().toLowerCase();
                if (!reference.isEmpty()
                        && (transferId.equalsIgnoreCase(reference) || transferId.startsWith(reference))) {
                    match = posting;
                    break;
                }
            }
            if (match == null) {
                unmatched.add(new ReconciliationItem(null, "STATEMENT", line.reference(), line.amountMinor(),
                        "on the statement (" + line.date() + ") but not in the ledger"));
            } else {
                used.add(match.getId());
                matched++;
            }
        }

        int missingInStatement = 0;
        long ledgerTotal = 0;
        for (Posting posting : ledger) {
            ledgerTotal += posting.getAmountMinor();
            if (!used.contains(posting.getId())) {
                missingInStatement++;
                unmatched.add(new ReconciliationItem(null, "LEDGER", posting.getTransferId().toString(),
                        posting.getAmountMinor(), "in the ledger but not on the statement"));
            }
        }

        ReconciliationRun run = runs.save(new ReconciliationRun(
                statementName, matched, unmatched.size() - missingInStatement, missingInStatement,
                ledgerTotal, statementTotal));

        List<ReconciliationItem> saved = unmatched.stream()
                .map(item -> items.save(new ReconciliationItem(
                        run.getId(), item.getSide(), item.getReference(), item.getAmountMinor(), item.getDetail())))
                .toList();

        return new Report(run.getId(), statementName, matched, unmatched.size() - missingInStatement,
                missingInStatement, ledgerTotal, statementTotal, saved);
    }

    List<StatementLine> parse(String csv) {
        List<StatementLine> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new java.io.ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))))) {
            String row;
            boolean first = true;
            while ((row = reader.readLine()) != null) {
                String trimmed = row.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String[] cells = trimmed.split(",");
                if (first && !cells[0].matches("\\d{4}-\\d{2}-\\d{2}")) {
                    first = false;
                    continue; // header row
                }
                first = false;
                if (cells.length < 3) {
                    throw new LedgerException(HttpStatus.BAD_REQUEST, "bad_statement_row",
                            "Every row needs date,reference,amount_minor: " + trimmed);
                }
                lines.add(new StatementLine(
                        LocalDate.parse(cells[0].trim()),
                        cells[1].trim(),
                        Long.parseLong(cells[2].trim())));
            }
        } catch (IOException | NumberFormatException error) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "bad_statement", "Could not read the statement: "
                    + error.getMessage());
        }
        return lines;
    }
}
