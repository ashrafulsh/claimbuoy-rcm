# ADR-003: Own schemas with StAEDI, imsweb as a second opinion

Date: 2026-12-24. State: accepted.

## Context

Health plans in the United States accept claims and send remittances in the X12 005010 layout. The product must read files of up to 200,000 claims from outside, write claims that others accept, and keep its public repository free of licensed text.

## Decision

- Files are read and written with our own schemas for the claim, the remittance, the syntax answer and the claim answer. Each position in them was read in a public document of the government; [the list](../licensing/schema-sources.md) names the pages.
- StAEDI 1.28.0 (Apache-2.0) checks files against these schemas while it streams them.
- The imsweb parser 1.17 is a second opinion in tests and never part of the product.
- The library `libs/x12` hands out one claim at a time and never holds a file. Only `edi` may use it.

## What was measured

| Gate | Result on 2026-12-24 |
|---|---|
| our claim file is accepted by our schema and by imsweb | 0 issues, 0 errors |
| our remittance is accepted by both | 0 issues, 0 errors. Without a `REF` of the payee imsweb says that there are too many of them; the test names this one message |
| 200,000 claims in one remittance with a heap of 256 MiB | 5.6 s from a file, 7 MiB in use at the end (limit: 60 s) |
| 2,000 invented claims written and read back | equal |
| 20,000 damaged files | no exception, no endless loop, 3.7 s |
| words of a guide in the library or the licensing folder | none |

Measured on the laptop of the README. The commands are the tests of the module.

## What StAEDI does not check

These gaps were found by tests, and the library closes them itself:

- the numbers of parent levels in `HL` segments;
- limits for the size of a file, a segment, an element and a claim;
- a second `ST` inside an open transaction, which made StAEDI throw;
- the shape of the envelope before anything is parsed, so letters as delimiters are refused.

## Rules that follow

- A claim that was handed out counts only when three ends say `accepted`: the end of its transaction, of its group and of its interchange. A wrong count refuses only its own level, so a caller must ask all three.
- A segment whose tag is not in the schema is reported with its text, and reading goes on. After 10,000 of them the report says `MORE` once and lists no further ones. A segment whose tag is in the schema but which stands in the wrong place, or has an error, refuses the transaction: money must not be skipped in silence.
- Half a pair of reason and amount in an adjustment refuses the transaction.
- An issue of the type `LIMIT_EXCEEDED` or with the detail `BROKEN` ends the reading. Nothing behind it in the file was looked at.
- Bytes outside the basic character set are read as ISO 8859-1, so one accent does not lose a payment file. Files we write contain the basic set only.
- A file that is not marked as a test is refused everywhere.
- A remittance that takes money instead of paying is refused, since no public source describes one.

## Alternatives

**imsweb in the product.** It builds the whole document in memory: 40,000 claims needed 353 MiB. It also has no 005010 maps for eligibility.

**A licence for the guides.** Its terms do not allow the content in an open repository.

**An own file format.** Safe, but then the product could not talk to anyone.

## Consequences

- A new kind of file needs a schema, rows in the source table and a sample.
- A later version of the layout is a new schema pack next to the old one, chosen by the version in the file.
- Rules of a single payer do not belong into the schema; they are data of the claim rules.
