# ADR-011: Every company brings its own code lists

Date: 2026-12-25. State: accepted.

## Context

A claim is full of codes: procedures, diagnoses, reasons, remarks. The owners of these lists sell licences. The program needs the lists to check a claim, and this repository is public.

## Decision

**The product ships no list.** It has a loader, and each company loads the lists it has a licence for. A person confirms the licence by name before the file is taken.

- A list belongs to one company. Two companies with the same list hold it twice, because each has a licence of its own and one of them may end.
- A list has a kind, a version and a first day. At any day one list of a kind is in use. A new list takes over from its first day, and claims with an older date of service are checked with the older one.
- A load goes in slices of 20,000 rows, each in its own transaction, so a file of millions of rows holds no long lock. The rows cannot be found before the list is switched on.
- A file is taken whole or not at all. A list that lacks a few codes would refuse right claims, and nobody would see why.
- The meaning of an adjustment reason (contract, denial, share of the patient) is a table that the company fills, with a row for one payer going before the row for all payers. The program holds no reason code. A reason without a row has the role `UNMAPPED`, and a person decides.

## Alternatives

**One list for all companies.** It saves space, but then the operator of the product passes licensed content on to others.

**Copying the file into a second table first.** It was planned. The slices go straight into the table instead: rows of a list that is not in use are already invisible, so a second table would only double the writing.

## Consequences

- Demo and tests use invented codes that start with `Z`, and a test refuses anything else.
- A file of 2.6 million pairs takes a while; the time is measured in the nightly run (`CodeLoadIT.millionsOfPairs`).
- Loading the same list for ten companies costs ten times the space.
