package com.akanksha.ledger.web;

import com.akanksha.ledger.domain.Account;
import com.akanksha.ledger.domain.AccountKind;
import com.akanksha.ledger.repo.AccountRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/accounts")
public class AccountController {

    public record CreateAccount(
            @NotBlank @Size(max = 120) String name,
            @NotNull AccountKind kind,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
            boolean overdraftAllowed) {
    }

    public record AccountView(UUID id, String name, String kind, String currency, long balanceMinor) {
    }

    private final AccountRepository accounts;

    public AccountController(AccountRepository accounts) {
        this.accounts = accounts;
    }

    @PostMapping
    public ResponseEntity<AccountView> create(@Valid @RequestBody CreateAccount request) {
        Account account = accounts.save(new Account(
                request.name().trim(), request.kind(), request.currency(), request.overdraftAllowed()));
        return ResponseEntity.created(URI.create("/api/accounts/" + account.getId()))
                .body(view(account));
    }

    @GetMapping
    public List<AccountView> list() {
        return accounts.findAll().stream().map(this::view).toList();
    }

    @GetMapping("/{id}")
    public AccountView get(@PathVariable UUID id) {
        return accounts.findById(id).map(this::view).orElseThrow(() -> new com.akanksha.ledger.service.LedgerException(
                HttpStatus.NOT_FOUND, "account_not_found", "No account " + id));
    }

    private AccountView view(Account account) {
        return new AccountView(account.getId(), account.getName(), account.getKind().name(),
                account.getCurrency(), accounts.balanceMinor(account.getId()));
    }
}
