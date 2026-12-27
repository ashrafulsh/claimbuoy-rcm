# Ledger

Every cent has two sides here. What an insurer owes is one side, what was charged is the other, and a movement that does not balance cannot be saved. Nothing in the ledger is ever changed: a correction is a new entry.

## What a visit books

A visit over 150.00 becomes final. On the same day, in the time zone of the practice, this entry is made:

| Account | Debit | Credit |
|---|---|---|
| 1100 Open at insurers | 150.00 | |
| 4000 Charges | | 150.00 |

Every line of the visit has a line of its own on the first account, with the insurer and the day of service. Without insurance the amount stands on 1200, open at patients. A line that charges nothing books nothing.

If the visit is taken back, a second entry turns the first one around, and the balance is zero again. A visit that has money on it cannot be taken back until the money is taken off.

What the answer of an insurer books is on [a page of its own](what-posts-where.md).

## The accounts

| Number | Account | Usual side | What stands there |
|---|---|---|---|
| 1010 | Bank | debit | money that arrived |
| 1020 | Promised by insurers | debit | a remittance announced it, the bank does not show it yet |
| 1100 | Open at insurers | debit | what an insurer still has to pay, for each line and insurer |
| 1200 | Open at patients | debit | what a patient still has to pay, for each line and patient |
| 2100 | Insurer money without a place | credit | paid, and nobody knows for what yet |
| 2200 | Patient money without a place | credit | paid ahead by a patient |
| 2300 | Money insurers will take back | credit | an insurer takes a payment back with a later one |
| 2310 | Carried to the next remittance | credit | a remittance that ended below zero |
| 2400 | Refunds to send | credit | approved, not sent |
| 4000 | Charges | credit | what the practices charged |
| 4100 | Contract write-down | debit | the part a contract gives away |
| 4110 | Government reduction | debit | a cut that the law makes |
| 4200 | Written off | debit | given up by a person, with a reason |
| 4210 | Given up | debit | a patient will not pay |
| 4300 | Interest | credit | paid by an insurer that was late |
| 5100 | Other adjustments of insurers | debit | fees and corrections that belong to no claim |

The accounts are the same for every company. Which of them are in use today is written in the [changelog](../../CHANGELOG.md).

## The screens

- **Ledger, Journal** lists the entries of a practice, by account and by day. An entry opens as two columns, with a link to the visit and to the entry that took it back.
- **Balance** on a visit shows every step from the charge to today.
- **Ledger, Months** closes a month. From then on what is booked for this month counts for the next open one, and the entry says which day was meant. A finance manager can open a month again and has to say why.

## How it is kept right

The program refuses an entry that does not balance, the database refuses it a second time, and every night the journal is compared with the balances. The decisions are written in [ADR-004](../../docs/adr/004-two-sides-checked-twice.md) and [ADR-005](../../docs/adr/005-corrections-are-new-entries.md).
