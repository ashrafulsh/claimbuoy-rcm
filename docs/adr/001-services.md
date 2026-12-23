# ADR-001: Six services

Date: 2026-12-24. State: accepted.

## Context

A billing system does three kinds of work that disturb each other. People edit claims and expect an answer at once. Files with up to 200,000 claims arrive from outside and are parsed for minutes. Money is posted under rules that nobody may bend, not even by a bug in a screen.

## Decision

Six services, each with its own database.

| Service | Reason to stand alone |
|---|---|
| `edge` | the only one reachable from outside; scaled for connections |
| `billing` | the busy interactive part; stays fast while files are processed |
| `edi` | parses hostile input, holds raw patient files, the only one with a route to partners |
| `ledger` | append-only rights and stricter roles; long posting jobs |
| `insight` | read side, may lag, needs Elasticsearch |
| `payersim` | plays an outside party; shares no library, never deployed to production |

No service reads the database of another or uses its code; an architecture test holds that line. `payersim` sits in its own network: it reaches its database and `edi`, and no broker or cache. The one exception is the profile `full`: Toxiproxy joins both networks there to break connections on purpose.

## Alternatives

**One modular application.** Cheaper to run and to change, and the better first choice for a small team. It was not taken because files, money and search fail in different ways, need different rights, and must not take each other down.

**More services**, for example one for notifications or one for denials. Nothing there scales or fails apart from its owner, so they stay inside `billing` and `ledger`.

## Consequences

- Facts travel as events, so a number on a dashboard can be a few seconds old. The pages say so.
- Each service needs an outbox, an inbox and its own keys. `libs/platform` will hold that code once.
- The stack needs 4.4 GiB for the daily profile.
