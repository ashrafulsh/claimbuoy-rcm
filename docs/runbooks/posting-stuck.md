# A payment of a payer is not in the ledger

Alert `posting-stuck`: a remittance waits to be posted for more than 15 minutes, or its entries are not the sum of the payment.

## What people see

The payment stands in **Payments of payers** as released, but the balances of its claims have not changed.

## How to confirm it

For the first demo company:

```
scripts/sql.sh --tenant A ledger "select remittance_id, state, claim_count, staged, posted, parked, total_cents, told_at, state_at from remit_posting where state in ('STAGING', 'POSTING', 'POSTED_WITH_DIFFERENCE') order by state_at"
```

## First action

| Shown | What it means | What to do |
|---|---|---|
| `STAGING`, `staged` below `claim_count` | Messages about claims are missing. | Look for them in [the messages that were put aside](dead-letters.md) and press **Replay**. Posting begins by itself when the last one is there. |
| `STAGING`, no `told_at` | The message that ends the remittance is missing. | The same. |
| `POSTING`, `posted` grows | A large file. | Wait. |
| `POSTING`, `posted` stands still after a restart of `ledger` | The old run has to be silent for 2 minutes before a new one goes on. | Wait 5 minutes. |
| `POSTING`, `posted` stands still for longer | The job stopped. It is tried again five times. After that it lies in **Messages**. | Repair the cause that the log of `ledger` names, then press **Replay**. The job goes on after the last claim that it booked. No claim is booked twice. |
| `POSTED_WITH_DIFFERENCE` | This should be impossible. Account 1020 of the remittance is not the payment. | Do not match a deposit. Compare the entries with the file, see below, and call a developer. |

```
scripts/sql.sh --tenant A ledger "select entry.kind, count(distinct entry.id), sum(line.amount_cents) from journal_line line join journal_entry entry on entry.id = line.entry_id where line.remittance_id = '<id>' and line.account_code = 1020 group by entry.kind"
```

## How to know it is over

The state is `POSTED` or `POSTED_WITH_EXCEPTIONS`, and the alert ends within a minute.

## Whom to tell

The finance manager of the company, before a month is closed.
