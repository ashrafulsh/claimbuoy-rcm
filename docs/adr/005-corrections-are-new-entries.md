# ADR-005: A correction is a new entry

Date: 2026-12-26. State: accepted.

## Context

People make mistakes and insurers change their minds. Somebody has to be able to take a posting back, and an auditor has to see what the books said on any day before.

## Decision

- Nothing in the journal is changed or deleted. The account that the service uses in the database may read and add, nothing else.
- What was wrong is taken back by its **mirror**: a second entry with all signs turned, which names the first one. An entry can be taken back once.
- A step that can rightly happen again, such as post, undo and post again, counts its attempts. The second real posting is a new entry, a repeated message is not.
- **A month can be closed** by a finance manager when it is over. What is booked for it later counts for the first day of the next open month and keeps the day it was meant for. A closed month is opened again only with a reason. Every reason is kept, and both steps leave an entry in the audit trail.
- A visit that carries money cannot be taken back. `billing` asks `ledger` first; without an answer the visit stays as it is. `ledger` looks once more when the message arrives, because a payment may have come in between. For that moment it holds the journal of the practice alone; postings share it.

## Alternatives

**Changing the entry and keeping the old one in a history table.** Then there are two truths, and every report must know which one it wants.

**Refusing entries for a closed month.** The work of the person who posts would stop because of a date. Moving the entry keeps the closed numbers as they were reported and loses nothing.

## Consequences

- A visit that was taken back shows two entries and a balance of zero.
- "Which month does this belong to" and "on which day was it meant" are two dates. A report has to say which one it uses.
