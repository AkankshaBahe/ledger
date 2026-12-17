package com.akanksha.ledger.web;

import com.akanksha.ledger.domain.Posting;
import com.akanksha.ledger.domain.Transfer;
import com.akanksha.ledger.repo.PostingRepository;
import com.akanksha.ledger.repo.TransferRepository;
import com.akanksha.ledger.service.LedgerException;
import com.akanksha.ledger.service.TransferService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/transfers")
public class TransferController {

    public record TransferRequest(
            @NotNull UUID sourceAccountId,
            @NotNull UUID destinationAccountId,
            @Positive long amountMinor,
            @NotBlank String currency) {
    }

    public record PostingView(UUID accountId, String direction, long amountMinor) {
    }

    public record TransferView(
            UUID id,
            UUID sourceAccountId,
            UUID destinationAccountId,
            long amountMinor,
            String currency,
            String status,
            String failureReason,
            Instant createdAt,
            Instant settledAt,
            List<PostingView> postings) {
    }

    private final TransferService transfers;
    private final TransferRepository transferRepository;
    private final PostingRepository postings;

    public TransferController(
            TransferService transfers, TransferRepository transferRepository, PostingRepository postings) {
        this.transfers = transfers;
        this.transferRepository = transferRepository;
        this.postings = postings;
    }

    @PostMapping
    public ResponseEntity<TransferView> create(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody TransferRequest request) {
        TransferService.Command command = new TransferService.Command(
                request.sourceAccountId(), request.destinationAccountId(),
                request.amountMinor(), request.currency());
        try {
            TransferService.Outcome outcome = transfers.transfer(idempotencyKey, command);
            TransferView body = view(outcome.transfer());
            // A replay answers 200 with the original transfer; a new one answers 201.
            return outcome.replayed()
                    ? ResponseEntity.ok(body)
                    : ResponseEntity.created(URI.create("/api/transfers/" + outcome.transfer().getId())).body(body);
        } catch (DataIntegrityViolationException lostRace) {
            // Two requests with the same key arrived together; the unique index
            // rejected one. Read back the winner and answer with it.
            TransferService.Outcome outcome = transfers.replay(idempotencyKey, command);
            return ResponseEntity.ok(view(outcome.transfer()));
        }
    }

    @GetMapping
    public List<TransferView> list(@RequestParam(defaultValue = "50") int limit) {
        return transferRepository.findAll(PageRequest.of(0, Math.min(limit, 200))).stream()
                .map(this::view)
                .toList();
    }

    @GetMapping("/{id}")
    public TransferView get(@PathVariable UUID id) {
        return transferRepository.findById(id)
                .map(this::view)
                .orElseThrow(() -> new LedgerException(HttpStatus.NOT_FOUND, "transfer_not_found",
                        "No transfer " + id));
    }

    private TransferView view(Transfer transfer) {
        List<PostingView> sides = postings.findByTransferId(transfer.getId()).stream()
                .map(posting -> new PostingView(posting.getAccountId(), posting.getDirection(), posting.getAmountMinor()))
                .toList();
        return new TransferView(
                transfer.getId(), transfer.getSourceAccountId(), transfer.getDestinationAccountId(),
                transfer.getAmountMinor(), transfer.getCurrency(), transfer.getStatus().name(),
                transfer.getFailureReason(), transfer.getCreatedAt(), transfer.getSettledAt(), sides);
    }
}
