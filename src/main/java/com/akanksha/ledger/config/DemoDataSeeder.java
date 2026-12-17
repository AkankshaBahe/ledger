package com.akanksha.ledger.config;

import com.akanksha.ledger.domain.Account;
import com.akanksha.ledger.domain.AccountKind;
import com.akanksha.ledger.repo.AccountRepository;
import com.akanksha.ledger.service.TransferService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

/**
 * Seeds a few accounts and transfers so the demo console has something to show.
 *
 * The opening balance is a transfer like any other, from an account that is
 * allowed to go negative. There is no "set the balance" path anywhere in the
 * application, which is the point of a ledger.
 */
@Component
public class DemoDataSeeder implements CommandLineRunner {

    private final AccountRepository accounts;
    private final TransferService transfers;
    private final boolean enabled;

    public DemoDataSeeder(
            AccountRepository accounts,
            TransferService transfers,
            @Value("${ledger.seed-demo-data:true}") boolean enabled) {
        this.accounts = accounts;
        this.transfers = transfers;
        this.enabled = enabled;
    }

    @Override
    public void run(String... args) {
        if (!enabled || accounts.count() > 0) {
            return;
        }
        Account opening = accounts.save(new Account("Opening balance", AccountKind.ASSET, "INR", true));
        Account walletA = accounts.save(new Account("Customer wallet A", AccountKind.ASSET, "INR", false));
        Account walletB = accounts.save(new Account("Customer wallet B", AccountKind.ASSET, "INR", false));
        Account merchant = accounts.save(new Account("Merchant payable", AccountKind.LIABILITY, "INR", false));

        transfers.transfer("seed-fund-a", new TransferService.Command(
                opening.getId(), walletA.getId(), 500_000, "INR"));
        transfers.transfer("seed-fund-b", new TransferService.Command(
                opening.getId(), walletB.getId(), 250_000, "INR"));
        transfers.transfer("seed-pay-merchant", new TransferService.Command(
                walletA.getId(), merchant.getId(), 125_000, "INR"));
        transfers.transfer("seed-a-to-b", new TransferService.Command(
                walletA.getId(), walletB.getId(), 30_000, "INR"));
    }
}
