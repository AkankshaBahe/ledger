# Ledger

A payments ledger with double-entry bookkeeping, exactly-once transfers, a settlement queue, reconciliation against a bank statement, metrics, and a load test whose numbers are below.

**Live demo:** https://ledger-tcwn.onrender.com

**First load:** free hosting sleeps after a quiet spell, so the first visit can take up to a minute. After that it is quick.

**Code:** https://github.com/AkankshaBahe/ledger

## What it does

- Accounts hold value. A **balance is never stored**: it is the sum of that account's postings, so the books cannot drift from the transactions that created them.
- A transfer writes exactly two postings, one credit and one debit, for the same amount. Debits minus credits per transfer must be zero, and the API reports any transfer where that is not true.
- Every transfer carries an **Idempotency-Key**. The same key returns the original transfer and moves no money. The same key with a different body is refused with 409.
- Transfers are **queued for settlement** in the same transaction that creates them, then settled by a worker that retries with backoff and dead-letters what keeps failing.
- **Reconciliation** takes a bank statement CSV and reports what matched, what is only on the statement, what is only in the ledger, and the totals on both sides.
- Metrics for every outcome, and an ops console that shows accounts, transfers, settlement state and reconciliation results.

## The four guarantees, and where each one lives

| Guarantee | Mechanism | Proof |
| --- | --- | --- |
| The books always balance | Two postings per transfer, equal and opposite | `/api/health` reports `unbalancedTransfers`, and a SQL query counts transfers whose postings do not sum to zero |
| No double spend | Both accounts locked `ORDER BY id FOR UPDATE`, balance re-read under the lock | `ConcurrencyTest.twoTransfersCannotSpendTheSameMoney` |
| Exactly once per key | Unique index on `transfer.idempotency_key` + request fingerprint | `ConcurrencyTest.theSameKeyFromManyThreadsCreatesOneTransfer`, 8 threads, one row |
| No deadlock between opposite transfers | Accounts are always locked in id order | `ConcurrencyTest.oppositeTransfersDoNotDeadlock`, 50 transfers in both directions at once |

## Architecture

```
client ── POST /api/transfers ──► TransferService ──┬─ lock accounts (FOR UPDATE, ordered)
                                                    ├─ check balance under the lock
                                                    ├─ insert transfer + 2 postings
                                                    └─ insert settlement_job   (same transaction)
                                                              │
                                              SettlementWorker (poll, SKIP LOCKED)
                                                              │
                                                    settlement gateway ── retry / dead letter
```

- **PostgreSQL** for the ledger. Flyway owns the schema; Hibernate is set to `validate`, so a migration that disagrees with the entities fails at startup instead of at 3am.
- **Redis** for the idempotency fast path and a per-client rate limit. Both degrade to an in-process implementation when Redis is unreachable, and `/api/health` says which one is active. The database unique index is the real guarantee; the cache only saves a round trip.
- **Money** is integer minor units (paise), single currency (INR). No floats anywhere, no `BigDecimal` rounding arguments.

## API

| Method | Path | What it does |
| --- | --- | --- |
| `POST` | `/api/accounts` | Create an account (ASSET or LIABILITY) |
| `GET` | `/api/accounts` | Accounts with derived balances |
| `POST` | `/api/transfers` | Move money. Requires `Idempotency-Key`; 201 on create, 200 on replay |
| `GET` | `/api/transfers/{id}` | One transfer with both postings |
| `POST` | `/api/reconciliations` | Upload a statement (`date,reference,amount_minor`) for an account |
| `GET` | `/api/health` | Database, unbalanced transfers, queue depth, cache mode |
| `GET` | `/api/ops/summary` | Counts by transfer status |
| `GET` | `/actuator/prometheus` | Metrics |

Errors are RFC 9457 problem details with a stable `code` (`insufficient_funds`, `idempotency_key_reused`, `rate_limited`, …).

## Tests

```bash
mvn test        # 13 tests, real PostgreSQL, no Docker
```

The suite starts a real PostgreSQL (embedded, downloaded by the build) rather than H2, because the behaviour under test — a row lock held across a read and a write, a unique index rejecting a concurrent insert, `SKIP LOCKED` — is exactly what an in-memory database fakes.

- **Concurrency**: two 60,000 transfers from a 100,000 wallet at the same instant — exactly one succeeds, final balance 40,000. The same key from 8 threads — all get one transfer id, money moves once. 25 transfers in each direction at once — no deadlock, all complete.
- **Settlement**: a queued transfer settles; a gateway that fails twice retries and settles on the third attempt; a gateway that always fails ends `DEAD` and the transfer ends `FAILED`.
- **API**: both sides written and balances move; same key returns the original; reused key with a different body is 409; insufficient funds is 422; missing key is 400; reconciliation reports one matched, one missing in ledger, one missing in statement.

## Load test

`loadtest/transfers.js` (k6): a constant arrival rate of new transfers, each with its own key. `loadtest/idempotency.js`: 200 requests with the *same* key from 50 virtual users, which must create exactly one transfer.

Both scripts were run against the live demo (Render free tier, one 0.1 CPU
instance, PostgreSQL on Neon in another region) on 17 Dec 2026.

```
idempotency.js  50 VUs, 200 requests, one shared key
  200/200 answered, 0 failures
  exactly one transfer created; source balance 75000 after 200 sends (expected 75000)
  p50 2.5s   p95 7.3s   max 8.8s

transfers.js    2 new transfers/second for 40s
  87 requests, 0 failures
  p50 815ms  p95 971ms  max 1.03s

transfers.js    8 new transfers/second for 45s (beyond what the free instance holds)
  196 requests, 12 timeouts, 123 iterations dropped
  p50 25.9s  p95 46.5s
```

Read those numbers as the shape of the free tier, not the shape of the service:
the same code answers in about 40ms per transfer locally, and the free instance
saturates somewhere above two transfers a second. What matters for the demo is
the first block: 200 simultaneous attempts with one idempotency key produced one
transfer, and the balance proves it.

## Running it

```bash
# needs a PostgreSQL and, optionally, a Redis
export DATABASE_URL=jdbc:postgresql://localhost:5432/ledger
export DATABASE_USER=ledger DATABASE_PASSWORD=ledger
mvn spring-boot:run        # http://localhost:8080, Flyway creates the schema
```

`SETTLEMENT_FAILURE_RATE` (default 0.05) makes the settlement gateway fail on purpose, so the retry and dead-letter paths are visible in the demo. Set it to 0 for a clean run.

## Design decisions worth knowing

**Balances are derived, never stored.** A stored balance is a second source of truth that can disagree with the postings. Summing postings is slower and always right; the fix if it ever became slow is a materialised view, not a mutable column.

**Locking in id order.** Two transfers in opposite directions touch the same two rows. Without a fixed order, each can hold one lock and wait for the other. Sorting the ids makes the deadlock impossible rather than merely unlikely.

**The idempotency check is a unique index, not a lookup.** A lookup followed by an insert has a race: two requests can both find nothing. The unique index makes the database the arbiter, and the loser reads back the winner's transfer.

**Settlement is an outbox, not a message broker.** The job row is written in the same transaction as the transfer, so there is no window where a transfer exists but is not queued. `SKIP LOCKED` gives the same "one worker takes one job" property a broker would, without another service to run.

**Failures are visible.** Settlement failures end in a dead-letter state with the reason on both the job and the transfer, and the counters separate `settled`, `retry` and `dead`. A ledger that silently drops a failed transfer is worse than one that refuses it.

## What I would add next

- Two-phase transfers (`authorise` then `capture`) for card-style flows.
- Multi-currency with an explicit FX posting pair, so a conversion is still two balanced postings.
- Reconciliation matching beyond amount plus reference: date windows, fuzzy reference, and a manual match endpoint for the leftovers.
- Outbox relay to Kafka for downstream consumers, keeping the same transactional write.
- Partitioned postings by month once the table is large, and a read model for balances.
