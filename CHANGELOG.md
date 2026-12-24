# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Versions follow [Semantic Versioning](https://semver.org/).

## Unreleased

### Added

- Build with six services, architecture rules, a coverage floor and a format check.
- Container stack with the profiles `core`, `search` and `full`, one login per service on every store and broker, and scripts that start it, make local passwords, and refuse to start on a machine that is too small.
- System check page: one button sends a message through Postgres, Kafka, RabbitMQ, the simulated partner, Redis and Elasticsearch, and names the part that did not answer within 15 seconds.
- Health endpoints of the six services.
- Continuous integration with unit, integration, browser, container and security jobs.
