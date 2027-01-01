# ClaimBuoy RCM

ClaimBuoy takes a finished patient visit and turns it into money that reconciles to the cent. It is a revenue cycle system for provider groups in the United States and for billing companies that work for many practices: claims, remittances, denials, patient balances, and a double-entry ledger underneath.

**State**: under construction. People can sign in, and an administrator gives them roles and practices. The services tell each other about changes over Kafka and RabbitMQ, and what could not be delivered waits on a page for the operator. The system check sends a message through every service, store and broker and shows which of them answered. A billing manager sets up providers, payers with their rules, code lists, fee schedules and contracts, and sees step by step what a payer should pay. The billing features come next. Features arrive one pull request at a time, and [CHANGELOG.md](CHANGELOG.md) says what is there.

Documentation: <https://ashrafulsh.github.io/claimbuoy-rcm/>

## Quick start

You need Linux or macOS, and Docker with 10 GiB of memory. On macOS the scripts need newer tools than the system has:

```
brew install bash coreutils gnu-sed gawk grep openssl@3 flock
export PATH="$(brew --prefix)/bin:$(for tool in coreutils gnu-sed gawk grep; do printf '%s:' "$(brew --prefix "$tool")/libexec/gnubin"; done)$(brew --prefix openssl@3)/bin:$PATH"
```

```
git clone https://github.com/ashrafulsh/claimbuoy-rcm.git && cd claimbuoy-rcm
scripts/start.sh core
```

Then open <http://localhost:21400>. `.local/secrets/demo-users.txt` lists the demo people and their passwords:

| User name | Company | Role | Sees |
|---|---|---|---|
| `fd.ada` | A | front desk | one practice |
| `coder.bo` | A | coder | all practices |
| `biller.cy` | A | biller | two of three practices |
| `poster.di` | A | payment poster, with code | all practices |
| `mgr.eve` | A | billing manager, with code | all practices, reads users |
| `fin.fay` | A | finance manager, with code | all practices |
| `admin.gil` | A | administrator, with code | users and practices |
| `audit.hal` | A | auditor | reads everything |
| `biller.ivo` | B | biller | one practice |
| `mgr.jun` | B | billing manager, with code | all practices |
| `ops.kit` | none | platform operator, with code | the system check and dead letters |

`scripts/secrets.sh code admin.gil` prints the one-time code of this moment.

The script checks memory and ports first, makes random passwords in `.local/secrets`, builds the images, and returns when every container is healthy. If something is missing it says so in one line and starts nothing. With Java 25 on the machine the build uses it, otherwise it runs in a container.

`scripts/secrets.sh show` prints the local logins. `scripts/stop.sh` stops the stack and keeps its data; with `--delete-data` it removes the data too.

| Profile | Memory | Adds |
|---|---|---|
| `core` | 4.4 GiB | everything for the daily work |
| `search` | 6.1 GiB | Elasticsearch and `insight` |
| `full` | 7.1 GiB | Grafana with metrics, logs and traces, and Toxiproxy for failure tests |

## Services

| Service | Port | Job |
|---|---|---|
| edge | 21400 | the only entry for browsers |
| billing | 21410 | patients, coverage, charges, claims, denials |
| edi | 21411 | partner files, the only one with a route to partners |
| ledger | 21412 | journal, payment posting, patient billing |
| insight | 21413 | search and dashboards |
| payersim | 21414 | plays the clearinghouse and the payers |

All ports are on `127.0.0.1`, between 21400 and 21450. Why there are six and not one: [ADR-001](docs/adr/001-services.md).

## Checks

```
scripts/check.sh            everything
scripts/check.sh --fast     without integration tests
scripts/scan.sh secrets|code|files|images
```

Browser tests against the running stack:

```
cd e2e && npm ci --ignore-scripts && npx playwright install chromium && npm test
```

A red row on the system check page: [runbook](docs/runbooks/system-check.md). Nobody can sign in: [runbook](docs/runbooks/sign-in-down.md). Many claims were rejected: [runbook](docs/runbooks/claims-rejected.md). A payment of a payer waits for a person: [runbook](docs/runbooks/remit-held.md). A payment is not in the ledger: [runbook](docs/runbooks/posting-stuck.md). An insurer took money without a reason: [runbook](docs/runbooks/takeback-unknown.md). Messages wait or fail: [outbox](docs/runbooks/outbox-stuck.md), [dead letters](docs/runbooks/dead-letters.md), [slow readers](docs/runbooks/consumer-lag.md). An entry of the audit trail was changed: [runbook](docs/runbooks/audit-chain-broken.md). The ledger differs from its balances: [runbook](docs/runbooks/ledger-difference.md). A protected value cannot be read: [runbook](docs/runbooks/sealed-value-unreadable.md).

In the profile `full`, Grafana on <http://localhost:21430> has the dashboards, alerts and traces.

Who may do what: [roles and permissions](docs/security/permissions.md). What the audit trail proves and where the keys are: [audit trail and keys](docs/security/keys.md). How tenants are kept apart: [ADR-002](docs/adr/002-sign-in-and-tenants.md). How a message arrives exactly once in effect: [ADR-007](docs/adr/007-delivery-between-services.md).

## Limits

- All data is invented. No real patient, payer, provider number or code list is in this repository. A company loads the [code lists](docs/licensing/code-sets.md) it has a licence for.
- What the product does not do: [limits](docs/limits.md).
- The clearinghouse and the payers are simulated. Nothing is sent to a real one.
- It has not been audited or certified, for HIPAA or anything else. Do not put real patient data into it.

## Licence

[Apache-2.0](LICENSE). Libraries and their licences: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Security problems: [SECURITY.md](SECURITY.md).
