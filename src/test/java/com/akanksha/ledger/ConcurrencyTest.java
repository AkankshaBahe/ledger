package com.akanksha.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.akanksha.ledger.domain.Account;
import com.akanksha.ledger.domain.AccountKind;
import com.akanksha.ledger.repo.AccountRepository;
import com.akanksha.ledger.repo.TransferRepository;
import com.akanksha.ledger.service.LedgerException;
import com.akanksha.ledger.service.TransferService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The tests that make the rest credible.
 *
 * Both of these run against real PostgreSQL with real row locks, because the
 * behaviour they check (a lock held across a read and a write, a unique index
 * rejecting a second insert) is exactly the behaviour an in-memory database
 * would fake.
 */
class ConcurrencyTest extends PostgresTestBase {

    @Autowired
    private TransferService transfers;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private TransferRepository transferRepository;

    private Account account(String name, boolean overdraft) {
        return accounts.save(new Account(name + " " + UUID.randomUUID(), AccountKind.ASSET, "INR", overdraft));
    }

    @Test
    void twoTransfersCannotSpendTheSameMoney() throws Exception {
        Account opening = account("opening", true);
        Account wallet = account("wallet", false);
        Account first = account("first", false);
        Account second = account("second", false);
        transfers.transfer("fund-" + UUID.randomUUID(),
                new TransferService.Command(opening.getId(), wallet.getId(), 100_000, "INR"));

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> spendToFirst = () -> {
                start.await();
                try {
                    transfers.transfer("race-a-" + UUID.randomUUID(),
                            new TransferService.Command(wallet.getId(), first.getId(), 60_000, "INR"));
                    return true;
                } catch (LedgerException refused) {
                    return false;
                }
            };
            Callable<Boolean> spendToSecond = () -> {
                start.await();
                try {
                    transfers.transfer("race-b-" + UUID.randomUUID(),
                            new TransferService.Command(wallet.getId(), second.getId(), 60_000, "INR"));
                    return true;
                } catch (LedgerException refused) {
                    return false;
                }
            };
            Future<Boolean> a = pool.submit(spendToFirst);
            Future<Boolean> b = pool.submit(spendToSecond);
            start.countDown();

            boolean firstSucceeded = a.get(20, TimeUnit.SECONDS);
            boolean secondSucceeded = b.get(20, TimeUnit.SECONDS);

            assertThat(List.of(firstSucceeded, secondSucceeded))
                    .as("exactly one of two 60k transfers from a 100k wallet may succeed")
                    .containsExactlyInAnyOrder(true, false);
            assertThat(accounts.balanceMinor(wallet.getId())).isEqualTo(40_000);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theSameKeyFromManyThreadsCreatesOneTransfer() throws Exception {
        Account opening = account("opening", true);
        Account wallet = account("wallet", false);
        Account destination = account("destination", false);
        transfers.transfer("fund-" + UUID.randomUUID(),
                new TransferService.Command(opening.getId(), wallet.getId(), 100_000, "INR"));

        String key = "one-key-" + UUID.randomUUID();
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        try {
            for (int index = 0; index < threads; index++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    TransferService.Command command = new TransferService.Command(
                            wallet.getId(), destination.getId(), 25_000, "INR");
                    try {
                        return transfers.transfer(key, command).transfer().getId().toString();
                    } catch (RuntimeException lostTheRace) {
                        // The unique index rejected this insert; read back the winner.
                        return transfers.replay(key, command).transfer().getId().toString();
                    }
                }));
            }
            start.countDown();
            List<String> ids = new ArrayList<>();
            for (Future<String> future : futures) {
                ids.add(future.get(30, TimeUnit.SECONDS));
            }

            assertThat(ids).containsOnly(ids.get(0));
            assertThat(transferRepository.findByIdempotencyKey(key)).isPresent();
            assertThat(accounts.balanceMinor(wallet.getId())).isEqualTo(75_000);
            assertThat(accounts.balanceMinor(destination.getId())).isEqualTo(25_000);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void oppositeTransfersDoNotDeadlock() throws Exception {
        Account opening = account("opening", true);
        Account left = account("left", false);
        Account right = account("right", false);
        transfers.transfer("fund-left-" + UUID.randomUUID(),
                new TransferService.Command(opening.getId(), left.getId(), 100_000, "INR"));
        transfers.transfer("fund-right-" + UUID.randomUUID(),
                new TransferService.Command(opening.getId(), right.getId(), 100_000, "INR"));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> leftToRight = pool.submit(() -> {
                start.await();
                for (int index = 0; index < 25; index++) {
                    transfers.transfer("ltr-" + index + "-" + UUID.randomUUID(),
                            new TransferService.Command(left.getId(), right.getId(), 1_000, "INR"));
                }
                return 25;
            });
            Future<Integer> rightToLeft = pool.submit(() -> {
                start.await();
                for (int index = 0; index < 25; index++) {
                    transfers.transfer("rtl-" + index + "-" + UUID.randomUUID(),
                            new TransferService.Command(right.getId(), left.getId(), 1_000, "INR"));
                }
                return 25;
            });
            start.countDown();
            assertThat(leftToRight.get(40, TimeUnit.SECONDS)).isEqualTo(25);
            assertThat(rightToLeft.get(40, TimeUnit.SECONDS)).isEqualTo(25);
        } finally {
            pool.shutdownNow();
        }
    }
}
