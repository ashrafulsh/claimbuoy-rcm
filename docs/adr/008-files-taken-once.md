# ADR-008: A file is kept as it came, taken in once, and never sent twice

Date: 2026-12-25. State: accepted.

## Context

Files with claims and payments go to a clearinghouse and come from it. A line breaks in the middle, a partner offers the same file again, a program stops between two steps. A payment that is read twice books money twice. A claim that is sent twice is denied as a duplicate, or worse, paid twice.

## Decision

**The original is the proof.** A file is stored sealed, byte for byte, before anything is read from it. The partner is told that we have it only after that is saved.

**Three checks keep a file from counting twice.**

1. The same bytes from the same partner: the file is marked as a duplicate and points to the first one.
2. The same control number from the same partner and sender on the same day with other bytes: the file is held back until a person decides.
3. The payment inside: `ledger` knows each payment by its own number. This check comes with the posting of payments.

**A file that we send is stored before its first byte leaves.** Its state says what we know: prepared, sent, or not confirmed. After a time-out we ask the partner by control number. Only when it says that it has nothing do the same bytes go out again. The partner keeps one file for one control number, so a first call that arrives late does no harm.

- Control numbers come from a counter in the same transaction that stores the file. A gap is allowed, a repeat is not.
- A file arrives in parts of 1 MB, each in a short transaction of its own. A slow partner therefore holds no transaction open, which would hold back the messages of every service ([ADR-007](007-delivery-between-services.md)). Parts of a file that never became whole are removed after an hour.
- Work on a file is guarded by a lease in its row, so two workers never read or send the same file at the same time.
- The name that a partner gives a file is text on a page. It is never part of a path.
- `edi` calls only the addresses that the installation lists, and follows no redirect.
- What our own people may see: everybody with the right for files sees their list. The content may hold patients of every practice, so it opens only for a person with access to all practices, and each look is recorded.

## Alternatives

**SFTP.** Most clearinghouses offer it. It has no answer to "did you get this file", so every time-out needs a person or a guess. The mailbox of this project has that question. An adapter for SFTP would need a list of what the partner holds; it is left out for now.

**Files on a disk or in an object store.** It is cheaper for large files. It would be a second store to back up, to seal and to restore to the same moment as the database.

**A new control number for each try.** Then the partner cannot see that two files are the same claim batch.

## Consequences

- A file of 50 MB is the largest that is taken. A larger one is noted and stays with the partner.
- Raw files fill the database of `edi`. They have to stay as long as the law asks for the records.
- A released file skips only the checks that a person waived, one release at a time. A file that was not read to its end cannot be released.
- A reading that breaks off is tried again, up to three times. Only then does a person have to look.
- While a partner is down, it is asked again at its own pace, once a minute by default. There is no circuit breaker yet; it comes with the calls that a person waits for.
