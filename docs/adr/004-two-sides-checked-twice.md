# ADR-004: Signed lines that add up to zero, checked by the program and by the database

Date: 2026-12-26. State: accepted.

## Context

Money moves here in many ways: charges, remittances, takebacks, transfers, write-offs, refunds. If every feature kept a balance of its own, a single wrong update would make a number wrong, and nobody could say since when.

## Decision

- Every movement is an **entry** in one journal, with two or more lines. A line holds signed cents: debit is positive, credit is negative. The lines of an entry add up to zero.
- Three things guard this, and none of them trusts the others:
  1. The class `JournalEntry` cannot be built unbalanced, with a line of zero, or with fewer than two lines.
  2. A constraint trigger adds up the lines when a transaction commits. The entry keeps the number of its lines, so a line that is missing or was added later is refused as well. A line belongs to the company and practice of its entry by a foreign key, so no setting of a session can hide one from the trigger.
  3. Every night the journal is compared with the balances, for each company. Any difference raises an alert.
- **Balances** are a table beside the journal and change in the same transaction. Their keys are locked in one order, so two postings cannot block each other for good.
- One database function makes the key of a balance. The posting and the nightly check both use it.
- The same source with the same kind is booked once. A message that comes twice finds the entry it made before.

## Alternatives

**A debit and a credit column.** People know it from paper. It allows lines with both or neither, and every sum needs two columns. The screens show two columns; the table does not need them.

**Balances added up from the journal when they are asked.** Nothing could differ then. The page of what is open would read every line ever written.

**A check in the program alone.** One statement by hand, or one new feature that goes around the class, would be enough to break the books without a trace.

## Consequences

- An entry holds 5,000 lines at most.
- A new kind of movement needs a kind, and a rule for which record is its source and whether it can repeat.
- The nightly check reads the whole journal of a company in one query. With years of data it has to go by months.
