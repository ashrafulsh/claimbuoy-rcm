# ADR-007: Facts are delivered at least once and applied once

Date: 2026-12-24. State: accepted.

## Context

A claim that is saved in `billing` must reach `ledger` and `insight`, and a payment that `ledger` posts must reach `billing`. If a fact is lost, two services disagree about money and nobody notices. A database and a broker cannot be changed in one transaction, so a service that saves and then sends can always stop between the two.

## Decision

**A service saves the message together with the change**, in the table `outbox` of its own database and in the same transaction. A relay in the service sends the rows to Kafka or RabbitMQ, waits for the confirms, and marks them.

**A reader saves which messages it handled**, in its table `inbox` and in the same transaction as their effect. A message that comes twice is skipped.

- The relay reads only rows whose transaction ended before every transaction that is still open. Without this rule a change that commits late would be overtaken by a later one of the same entry.
- One copy of a service sends at a time. It holds a lock of the database that ends with its connection.
- A reader tries three more times, after 1, 5 and 25 seconds. Then the event is put aside, and later events of the same entry follow it, so that their order stays. Other entries go on. A person replays or discards it on the page Dead letters.
- Jobs go through RabbitMQ with quorum queues, which delay and count the tries themselves. A job that calls something outside is guarded by a lease in its own row.
- One file, [messages.yaml](../../contracts/messages.yaml), names every topic and queue with its writers, readers and kinds of message. The services make their topics and queues from it, and the rights of each service on the brokers come from it.
- The payload of every event has a schema in [contracts/events](../../contracts/events). A script refuses a change that an older reader could not understand.

## Alternatives

**Transactions of Kafka.** They make reading and writing inside Kafka exact. Here every effect is in PostgreSQL, which they do not cover, so the inbox would still be needed, and they cost a coordinator, a fixed name for each producer and slower reads.

**Change data capture**, for example Debezium. It needs no relay in the service. It adds a system to run that reads the whole write log, with patient data in it, and it binds the events to the tables.

**Sending directly after the commit.** It loses the message when the service stops in between.

## Consequences

- A fact arrives a fraction of a second after the change. The pages say from when their numbers are.
- PostgreSQL knows open transactions only for the whole server. One long writing transaction holds back the messages of every service. No writing transaction may take more than 10 seconds; the database ends idle ones after 60 seconds, and an alert fires when a message waits for more than 60 seconds.
- After a crash messages arrive twice. That is normal and is counted, not reported.
- Services share the exchanges `cb.work` and `cb.dead`. Both are topic exchanges, although every key names exactly one queue: only for this kind can RabbitMQ limit the keys that a login may send with or listen to. A service can therefore put jobs only into the queues that the file gives it, and cannot copy the jobs of another one. No service may make or delete an exchange; they are in the definitions that RabbitMQ loads.
- A queue is made by its reader. Until then its jobs wait in the outbox of the writer, and the alert for old messages tells about it. The same holds for a topic that is missing or that the service may not write to. Other queues and topics go on.
- Logs never show the text of an error, because PostgreSQL puts values of a row into it. They show the class, the code and the place in the program.
