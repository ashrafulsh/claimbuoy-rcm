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
- Eleven invented people of two invented companies, made by `scripts/seed.sh people`.
- Health endpoints of the six services.
- Continuous integration with unit, integration, browser, container and security jobs.
