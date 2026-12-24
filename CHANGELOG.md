# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Versions follow [Semantic Versioning](https://semver.org/).

## Unreleased

### Added

- Build with six services, architecture rules, a coverage floor and a format check.
- Container stack with the profiles `core`, `search` and `full`, one login per service on every store and broker, and scripts that start it, make local passwords, and refuse to start on a machine that is too small.
- System check page: one button sends a message through Postgres, Kafka, RabbitMQ, the simulated partner, Redis and Elasticsearch, and names the part that did not answer within 15 seconds.
- Design foundation of the pages: tokens, shared parts for lists, forms, states and confirmations, a gallery of them in difficult states, and guards for colours, chunk sizes, pictures and accessibility. An unknown address answers with status 404 and a page that says so.
- X12 library for `edi`: writes 837P claim files, reads 835, 999, 277CA and TA1 files of any size with our own schemas, and checks that a remittance adds up. `scripts/x12.sh inspect <file>` prints what a file holds.
- Health endpoints of the six services.
- Continuous integration with unit, integration, browser, container and security jobs.
