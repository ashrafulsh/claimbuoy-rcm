# Services and stores

```mermaid
flowchart TB
  person([People in the billing office]) --> edge
  keycloak[Keycloak: sign-in] --- edge
  edge[edge: the only entry] --> billing & edi & ledger & insight
  billing[billing: patients, claims, denials]
  edi[edi: partner files]
  ledger[ledger: journal, posting]
  insight[insight: search, dashboards]
  edi <--> payersim[payersim: plays clearinghouse and payers]
  billing & edi & ledger --> kafka[(Kafka: facts)]
  kafka --> insight & ledger & billing
  billing & edi & ledger <--> rabbit[(RabbitMQ: work)]
  insight --> elastic[(Elasticsearch)]
```

A browser reaches only `edge`. It holds the session, checks the origin of every write and passes the call on with a token. Behind it stand four services for the work and one that plays the outside world.

- Each service has **its own database** in PostgreSQL and reads no other. Every table of a company is behind row security, so a query without a company finds nothing.
- **Kafka carries facts** that several services want to know. **RabbitMQ carries work** that one service does once. Both are fed from a table in the same transaction as the change, so nothing is lost and nothing is announced that did not happen. [Topics and queues](messages.md), [ADR-007](../../../docs/adr/007-delivery-between-services.md).
- **Redis** holds sessions, limits and copies that may vanish at any time.
- **Elasticsearch** belongs to `insight` and can be built again from the facts.
- `payersim` shares no code with the others and sits in a network of its own.

Why six services and not one: [ADR-001](../../../docs/adr/001-services.md).
