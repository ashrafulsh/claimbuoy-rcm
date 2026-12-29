# An insurer took money and gave no reason

There is a task `TAKEBACK_UNKNOWN`: account 2300 of an insurer is above zero.

## What people see

A deposit is smaller than the sum of its claims. The remittance has an entry `WO` that lowers the payment, and no earlier remittance announced it.

## How to confirm it

**Tasks about money** in the menu shows the task, and **Provider level** shows the entries with their references. In the database, for the first demo company:

```
scripts/sql.sh --tenant A ledger "select task.created_at, task.payer_id, entry.remittance_id, entry.reference, entry.amount_cents from ledger_task task join provider_adjustment entry on entry.id = task.subject_id where task.kind = 'TAKEBACK_UNKNOWN' and task.state = 'OPEN' order by task.created_at"
```

All takebacks of that insurer, the announced ones below zero:

```
scripts/sql.sh --tenant A ledger "select entry.created_at, posting.trace_no, entry.reference, entry.amount_cents, entry.linked_posting_id from provider_adjustment entry join remit_posting posting using (remittance_id) where entry.payer_id = '<payer>' and entry.reason in ('WO', '72') order by entry.created_at"
```

## First action

| Shown | What it means | What to do |
|---|---|---|
| `reference` holds a claim number of the insurer | It took back the payment of that claim. | Look for the claim. If no reversal came, ask the insurer for the remittance that has it. If the number is written wrongly, name the right one at the entry on **Provider level**. |
| `linked_posting_id` is set | The reversal of that claim is known. | Compare the two amounts. |
| `reference` is empty or unknown | The money may be from before ClaimBuoy, or for another practice. | Call the insurer with the number of the payment. Then name the claim at the entry, or close the task with what the insurer said. |

## How to know it is over

The task closes by itself with the next takeback entry of this insurer, when account 2300 is not above zero any more. A person can close it with a note.

## Whom to tell

The finance manager of the company. An insurer has a time limit for taking money back, and an objection has one too.
