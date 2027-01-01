# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Versions follow [Semantic Versioning](https://semver.org/).

## Unreleased

### Added

- Build with six services, architecture rules, a coverage floor and a format check.
- Container stack with the profiles `core`, `search` and `full`, one login per service on every store and broker, and scripts that start it, make local passwords, and refuse to start on a machine that is too small.
- System check page: one button sends a message through Postgres, Kafka, RabbitMQ, the simulated partner, Redis and Elasticsearch, and names the part that did not answer within 15 seconds.
- Design foundation of the pages: tokens, shared parts for lists, forms, states and confirmations, a gallery of them in difficult states, and guards for colours, chunk sizes, pictures and accessibility. An unknown address answers with status 404 and a page that says so.
- X12 library for `edi`: writes 837P claim files, reads 835, 999, 277CA and TA1 files of any size with our own schemas, and checks that a remittance adds up. `scripts/x12.sh inspect <file>` prints what a file holds.
- Sign-in at Keycloak with a second factor for five roles. The browser holds one `HttpOnly` cookie and no token.
- Tenants, practices, users and nine roles. Forced row-level security on every table with data of a tenant, permissions read from the API contracts, and refusals that are tested for every address. [ADR-002](docs/adr/002-sign-in-and-tenants.md)
- Pages for users and practices, and a choice of the client in view in the header, which the lists of claims will follow.
- Repeated calls with the same `Idempotency-Key` get the first answer again; changes need the version they were made from.
- Limits at the edge: 20 requests a second for a person, 10 sign-ins a minute for an address.
- Twelve invented people of two invented companies, made by `scripts/seed.sh people`.
- Messages between the services: saved with the change they tell about, sent in order, applied once, repeated when they fail, and kept for a person when they keep failing. Changes of companies and practices reach the other services this way. [ADR-007](docs/adr/007-delivery-between-services.md)
- Page for messages that could not be handled, where the platform operator replays or discards them.
- One trace from the browser over the brokers to the last reader. Logs and traces show only fields on a list, with e-mail addresses, member ids and tax ids masked.
- Audit trail: every write, denied request, sign-in and sign-out leaves an entry in a chain of hashes, written in the same transaction. Copies and daily anchors outside the databases show when a chain was changed or cut. `scripts/audit-verify.sh` checks all chains. [Audit trail and keys](docs/security/keys.md)
- Keys for each company and service, sealed columns, search in sealed values by exact match, sealed names in events, and a new version of a key without a stop.
- Providers with a checked NPI, payers, and payer rules with dates: how long a claim may take, how corrections, authorizations and appeals go. A claim uses the rule of its date of service.
- Tax id of a practice, sealed in the database and masked on the screen. Showing all digits leaves an entry in the audit trail.
- Code lists that a company loads itself after it confirmed the licence. Every row is checked, and one switch puts a list in use from its first day on. [Code lists](docs/licensing/code-sets.md), [ADR-011](docs/adr/011-code-lists-of-the-customer.md)
- The meaning of each adjustment reason, for every payer or for one.
- Fee schedules, and contracts of a practice with a payer. A contract in use never changes: a new version takes over from its first day, and the old one keeps the days before.
- The expected price of a claim line, with every step of the sum: the contract, the term, the fee, the reduction of a second procedure, one rounding, and the limit of the charge. A line without a price says why and is never a zero. A page to try prices.
- Demo payers, providers, contracts and invented codes, and a test that refuses codes that look real.
- Patients with names, birth dates, addresses and member ids sealed in the database. A look-up by number, member id, or last name with birth date finds them by a keyed hash. Somebody who looks known is created only with a reason. [Data inventory](docs/security/data.md)
- Coverages with an order, days, and the person who holds the insurance. One place in the order is taken once on a day, and a new member id begins a new coverage. Hints show a missing first payer and the birthday rule, and decide nothing.
- Good faith estimate for a patient who pays alone.
- 400 invented patients with 520 coverages, registered through the pages' own interface.
- Exchange of files with partners over a signed mailbox. Each file is taken in once, kept sealed as it came, and confirmed only after it is stored. A reused control number, a broken file or one of another partner is held back until a person releases it. [ADR-008](docs/adr/008-files-taken-once.md), [Partner protocol](docs/partner-protocol.md)
- Control numbers for envelope, group and transaction. A file whose sending timed out is asked about before the same bytes go out again.
- Answers to envelopes (TA1) and to remittance files (999), and the answers of partners matched with what we sent.
- Pages for partners with a test of the line, and for files with their envelopes, transactions, answers and text.
- A simulated partner with its own page: sample files, the same file again, a reused number, a broken file, refused envelopes, and a button that makes waiting answers due.
- Three dashboards and nine alerts in Grafana, each alert with a runbook.
- `scripts/kafka.sh` and `scripts/rabbit.sh` to look into the brokers; the rights of every service on them come from `contracts/messages.yaml`.
- Schemas of all events and a check that refuses a change that a reader could not follow.
- Health endpoints of the six services.
- Continuous integration with unit, integration, browser, container and security jobs.
- Documentation site, built from the documents of the repository and published with every change to them.
- Eligibility: the front desk asks a payer whether a coverage is active and sees copayment, share and deductible. A payer that needs longer than 20 seconds is asked again from a queue, and an unclear answer is never shown as active. An ended coverage or another member id can be applied to the record.
- Planned visits, one by one or from a file, and a check of their coverages every night.
- Prior authorizations by a 278 message, by FHIR or by a person who asks the payer. A request that the payer decides later is asked again every 6 hours, and approved units are counted down and never overused. [ADR-009](docs/adr/009-two-routes-for-an-authorization.md)
- Visits with diagnoses and charge lines, written by keyboard alone or loaded from a file. Notes beside the lines name what a payer may stumble over. A final visit is frozen, and after its day only a second person can take it back.
- Price lists of the practices. A charge begins with the listed price, and another amount is marked.
- Claim check: every final visit is checked against rules that say what would be refused, why, and where to repair it. A billing manager can accept an error with a reason. [ADR-006](docs/adr/006-rules-in-json.md)
- Rules that a billing manager writes without a release, in numbered sets that never change once published. A draft is tried on up to 5,000 past visits before it can be used.
- Double-entry ledger: a final visit books its charges on 1100 or 1200 and on 4000, a visit that is taken back books the mirror. An entry that does not balance is refused by the program and by the database, nothing in the journal can be changed, and every night the journal is compared with the balances. The other accounts wait for the features that move money. [ADR-004](docs/adr/004-two-sides-checked-twice.md), [ADR-005](docs/adr/005-corrections-are-new-entries.md)
- Journal, months that a finance manager closes and opens again, and the balance on each visit. A visit with money on it cannot be taken back.
- A claim for every final visit with a coverage, with the expected price of each line and the last day on which the payer takes it. Claims that pass the check are put into a batch, each one exactly once, also when two people press the button together. Corrections and voids follow the rule of the payer, and a try that fails leaves the decision of the payer as it was.
- Address of a practice. Without it and the tax id no claim leaves.
- Claims leave as 837P files. A batch goes out once, also when the service stops or the line breaks in the middle: ClaimBuoy asks the clearinghouse whether it has the file before it sends anything again. A batch that nobody can settle waits for a person, with the reason and what can be done. [Life of a claim](site/pages/claims.md)
- Pages for claims, one claim and one batch: choose and submit, see on one line where a claim is and how many days are left, correct it or take it back.
- Answers of the clearinghouse and the payer move each claim: at the clearinghouse, at the payer, or rejected with the stage and the reason. Any order of the same answers gives the same result, and answers that contradict each other wait for a person. A filing limit is met only when the payer has the claim. [Rejected or denied](site/pages/rejected-or-denied.md)
- Rejected claims grouped by reason, with the days left and a link to the record that needs the correction.
- Silence is noticed. The rule of a payer says how long a file, a claim and a decision may take. After that the claim waits for a person with the reason, or ClaimBuoy asks the payer with a 276 and shows what its 277 says. [When nobody answers](site/pages/when-nobody-answers.md)
- **Ask the payer** on the page of a claim. The answer never moves the claim or its money. A person who closes the task of a claim now writes down why.
- Payments of payers. Each 835 is read claim by claim and checked on three levels before anything of it goes on: the line, the claim, the whole payment. A payment that does not add up goes nowhere, and one that may be a duplicate waits beside the earlier one until a person decides. [How an 835 adds up](site/pages/how-an-835-adds-up.md)
- The simulator pays. It answers each claim by the contracts of the demo, and the last digits of the member id make it deny, bundle, split, send twice or send a wrong total.
- Payments are booked by themselves, claim by claim: paid, written down by contract, owed by the patient. A denied amount stays open at the insurer. A claim that does not fit is put aside with its reason, its money is booked on 2100, and the rest of the file goes on. A job that is stopped goes on where it was. [What posts where](site/pages/what-posts-where.md), [ADR-010](docs/adr/010-a-denial-books-nothing.md)
- Page for payments that wait, grouped by reason with their money and age. The claim of the payer stands beside ours. A person chooses the claim or the lines, tries again after a reason got its meaning, accepts an overpayment, posts by hand within what the file gives up, or dismisses a claim without money. A claim that arrives within an hour after its payment is booked by itself. [What posts where](site/pages/what-posts-where.md)
- Deposits, written by hand or loaded from a file. A deposit finds its payment by number, amount and day, and moves the money from 1020 to 1010. What does not fit waits for a person, a match can be taken back with a reason, and payments without a deposit are listed after 4 business days. [What posts where](site/pages/what-posts-where.md)
- A payment of a payer shows how many of its claims are booked. A month with payments that wait for a person cannot be closed.
- A claim shows whether it is paid, paid in part or denied, and closes when the insurer owes nothing more.
- Takebacks of payers. A payment that is turned around is booked with the opposite of what was booked, and the corrected answer after it. Changes of a payment as a whole have their own accounts: takebacks, carried amounts, interest and the rest. [When a payer takes money back](site/pages/when-a-payer-takes-money-back.md)
- **Unpost** for one claim or a whole payment. It books the opposite entry and erases nothing. Above 1,000 dollars, and for every whole payment, a second person has to agree on the page **Approvals**.
- A takeback that nobody can explain is accepted as a cost, and more is given up by hand than the file does, once a second person agrees.
- Pages for the entries of the provider level and for tasks about money, and the balance of a claim shows each answer of the payer as its own block.
- An approval with a sign-in older than 10 minutes leads to the sign-in and back to the page.
- The scripts run on macOS as well as on Linux.

### Fixed

- A file of a partner that is handed in by hand may have 50 MB, as the page says. The gateway refused it above 1 MB.
- An empty choice in an address, like `?state=`, is refused with 400. It was taken as no filter, so the answer held more than was asked for.
- The address of a page answers 200 when it is opened directly. Pages added after the first ones were shown with the status 404.
- Two equal requests with the same `Idempotency-Key`, the second one in the instant the first one was saved: the second ran again and could be refused with 422. It now gets the first answer.
