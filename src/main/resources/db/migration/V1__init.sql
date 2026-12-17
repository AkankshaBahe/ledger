-- Accounts hold value. Balance is never stored: it is the sum of postings.
create table account (
    id                 uuid primary key,
    name               text        not null,
    kind               text        not null check (kind in ('ASSET', 'LIABILITY')),
    currency           varchar(3)     not null,
    overdraft_allowed  boolean     not null default false,
    created_at         timestamptz not null default now()
);

-- One transfer is one intent to move money, identified by the client's key.
create table transfer (
    id                      uuid primary key,
    idempotency_key         text        not null unique,
    request_fingerprint     text        not null,
    source_account_id       uuid        not null references account (id),
    destination_account_id  uuid        not null references account (id),
    amount_minor            bigint      not null check (amount_minor > 0),
    currency                varchar(3)     not null,
    status                  text        not null check (status in ('PENDING', 'SETTLED', 'FAILED')),
    failure_reason          text,
    created_at              timestamptz not null default now(),
    settled_at              timestamptz
);

-- The two sides of the transfer. Sum of debits equals sum of credits, by
-- construction: exactly one debit and one credit of the same amount.
create table posting (
    id            bigserial primary key,
    transfer_id   uuid        not null references transfer (id) on delete cascade,
    account_id    uuid        not null references account (id),
    direction     varchar(1)     not null check (direction in ('D', 'C')),
    amount_minor  bigint      not null check (amount_minor > 0),
    created_at    timestamptz not null default now(),
    unique (transfer_id, account_id, direction)
);
create index posting_account_idx on posting (account_id);

-- The outbox the settlement worker drains. Written in the same transaction as
-- the transfer, so a transfer without a job cannot exist.
create table settlement_job (
    id               bigserial primary key,
    transfer_id      uuid        not null unique references transfer (id) on delete cascade,
    status           text        not null check (status in ('QUEUED', 'DONE', 'DEAD')),
    attempts         int         not null default 0,
    next_attempt_at  timestamptz not null default now(),
    last_error       text,
    created_at       timestamptz not null default now(),
    updated_at       timestamptz not null default now()
);
create index settlement_due_idx on settlement_job (status, next_attempt_at);

-- Reconciliation: one run per uploaded statement, with the lines that did not
-- match kept for inspection.
create table reconciliation_run (
    id                     uuid primary key,
    statement_name         text        not null,
    created_at             timestamptz not null default now(),
    matched                int         not null default 0,
    missing_in_ledger      int         not null default 0,
    missing_in_statement   int         not null default 0,
    ledger_total_minor     bigint      not null default 0,
    statement_total_minor  bigint      not null default 0
);

create table reconciliation_item (
    id            bigserial primary key,
    run_id        uuid        not null references reconciliation_run (id) on delete cascade,
    side          text        not null check (side in ('LEDGER', 'STATEMENT')),
    reference     text,
    amount_minor  bigint      not null,
    detail        text
);
create index reconciliation_item_run_idx on reconciliation_item (run_id);
