# A payment of a payer waits for a person

Alert `remittance-held`: a remittance is held, or may be a duplicate, for more than a day.

## What people see

The payment stands in **Payments of payers** as *held* or *may be a duplicate*. Nothing of it is in the ledger. The bank may have the money already, so the balances of its claims look too high.

## How to confirm it

1. Open **Payments of payers** and choose the state **held**, then **may be a duplicate**.
2. The same for the first demo company in the database:

```
scripts/sql.sh --tenant A edi "select id, state, reason, payer_name, trace_no, total_cents, state_at from remittance where state in ('HELD', 'DUPLICATE_SUSPECT') order by state_at"
```

## First action

| Shown | What it means | What to do |
|---|---|---|
| Payment does not add up | The claims and the provider level entries give another sum than the payment. | Ask the payer for a corrected file. Then **Discard** this one. It cannot be released. |
| Payment below zero, too many provider level entries | The payer broke a rule of the format. | The same. |
| Payee not known | No practice of the company has the number of the payee. | A person who may change partners and read remittances chooses the practice. When the practice is new, set it up first. |
| Payer not known | The payer is not among those behind this partner. | Add the payer to the partner, or let the same person choose it. |
| May be a duplicate | An earlier payment has the same payer, payee and number. | Compare the two on the page. All claims the same: **Discard**. Other claims: ask the payer, then **It is a different payment**. |

[How an 835 adds up](../../site/pages/how-an-835-adds-up.md) shows the sums.

## How to know it is over

The alert ends when no payment has waited for more than a day.

## Whom to tell

The billing manager of the company, because money that arrived is not booked.
