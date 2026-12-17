package com.akanksha.ledger.web;

import com.akanksha.ledger.domain.ReconciliationItem;
import com.akanksha.ledger.domain.ReconciliationRun;
import com.akanksha.ledger.repo.ReconciliationItemRepository;
import com.akanksha.ledger.repo.ReconciliationRepository;
import com.akanksha.ledger.service.LedgerException;
import com.akanksha.ledger.service.ReconciliationService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/reconciliations")
public class ReconciliationController {

    public record ItemView(String side, String reference, long amountMinor, String detail) {
    }

    public record ReportView(
            UUID runId,
            String statementName,
            int matched,
            int missingInLedger,
            int missingInStatement,
            long ledgerTotalMinor,
            long statementTotalMinor,
            List<ItemView> items) {
    }

    private final ReconciliationService service;
    private final ReconciliationRepository runs;
    private final ReconciliationItemRepository items;

    public ReconciliationController(
            ReconciliationService service, ReconciliationRepository runs, ReconciliationItemRepository items) {
        this.service = service;
        this.runs = runs;
        this.items = items;
    }

    @PostMapping
    public ReportView upload(@RequestParam UUID accountId, @RequestParam MultipartFile file) throws IOException {
        String csv = new String(file.getBytes(), StandardCharsets.UTF_8);
        ReconciliationService.Report report =
                service.reconcile(accountId, file.getOriginalFilename() == null ? "statement.csv" : file.getOriginalFilename(), csv);
        return new ReportView(report.runId(), report.statementName(), report.matched(),
                report.missingInLedger(), report.missingInStatement(),
                report.ledgerTotalMinor(), report.statementTotalMinor(),
                report.items().stream().map(this::view).toList());
    }

    @GetMapping("/{id}")
    public ReportView get(@PathVariable UUID id) {
        ReconciliationRun run = runs.findById(id)
                .orElseThrow(() -> new LedgerException(HttpStatus.NOT_FOUND, "reconciliation_not_found",
                        "No reconciliation run " + id));
        List<ItemView> lines = items.findByRunId(id).stream().map(this::view).toList();
        return new ReportView(run.getId(), run.getStatementName(), run.getMatched(), run.getMissingInLedger(),
                run.getMissingInStatement(), run.getLedgerTotalMinor(), run.getStatementTotalMinor(), lines);
    }

    private ItemView view(ReconciliationItem item) {
        return new ItemView(item.getSide(), item.getReference(), item.getAmountMinor(), item.getDetail());
    }
}
