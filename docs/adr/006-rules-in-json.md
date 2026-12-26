# ADR-006: Rules for claims are data in a small language

Date: 2026-12-26. State: accepted.

## Context

A payer refuses a claim for reasons that can be seen before it is sent. Which reasons count differs by payer and changes every few months. A billing manager must be able to add a reason without a release, and months later somebody has to see why a claim was stopped.

## Decision

A rule is JSON: a condition, a text, a way to repair it, and the payers and clients it is for. The condition is made of 9 comparisons, `exists`, `missing`, `count`, `all`, `any`, `not`, and `forAny` and `forEach` over lines or diagnoses. Four ready checks answer what needs another list: pairs of codes, most units, authorization, a second visit with the same service.

- **It cannot hang and cannot reach anything.** At most 8 levels and 100 parts, only named fields, no arithmetic, no script. `matches` takes a mask such as `ZZ3*`, not a regular expression.
- **Everything is read first.** The facts about a claim are complete before the first rule runs, so a rule never asks the database. The number of rules does not change the number of queries.
- **A comparison with a missing value is false.** Whoever looks for something missing asks with `missing`.
- **Published sets never change.** Rules live in numbered sets: a draft, the published ones, the replaced ones. A trigger of the database refuses a change of a rule that is not in a draft. Each check keeps the number of its set, and each finding keeps the values that the rule read.
- **No publishing without a test.** The draft runs on up to 5,000 of the newest final visits and shows what it would find more and less. A rule that fires on more than a quarter of them has to be agreed to.
- **A rule that breaks stops the claim.** It becomes an error of its own. It never passes silently.

## Alternatives

**Drools or another rule engine.** A second language beside Java, a large library, and texts that a biller cannot read.

**Scripts written by the customer.** They can loop for ever and reach data of others. Holding them in needs a sandbox, which is more work than the language.

**Rules in Java.** Every change of a payer would need a release.

## Consequences

- A condition that the language cannot say needs a new field or a ready check, and that is a release.
- `forEach` stands only at the outside, so one finding belongs to one line.
- A manager may accept an error with a reason. It holds as long as the content of the visit and the values that the rule read stay the same; days that pass do not end it.
- The first rules come with the program and are put in place for a company when its first visit is checked. A newer release does not change the rules of a company.
