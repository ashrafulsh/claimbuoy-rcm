# System check shows a red row

The page `http://localhost:21400/system-check` sends one message through every part of the system. A row that is still without an answer after 15 seconds turns red, and the page names it.

## First look

```
docker ps --all --filter label=com.docker.compose.project=claimbuoy-rcm --format 'table {{.Names}}\t{{.Status}}'
```

A container that is stopped, restarting or unhealthy is almost always the cause. The table names the containers behind each row.

| Red row | Path of the message | Look at |
|---|---|---|
| Postgres | `billing` writes the check | `postgres`, then `billing` |
| Kafka | `billing` sends to the topic `cb.platform.check.v1` and reads it back | `kafka`, then `billing` |
| RabbitMQ and partner | `billing` puts a message on the queue `cb.platform.ping`, `edi` calls `payersim` and answers on Kafka | `payersim`, `edi`, `rabbitmq` |
| Redis | `billing` stores the id under `cb:check:last` | `redis` |
| Search | `insight` reads the topic, writes to the index `cb-check` and answers on Kafka | `elasticsearch`, `insight` |

Kafka carries the answers of two other rows. When Kafka, RabbitMQ and Search are red together, start with Kafka.

"Off in this profile" is no fault: Elasticsearch runs only in the profiles `search` and `full`.

## The page shows an error instead of rows

- **This part of ClaimBuoy does not answer**: `edge` runs and `billing` does not.
- **The database cannot be reached**: `billing` runs and Postgres does not.
- **The server cannot be reached**: `edge` itself is down.

The error shows a trace id. The services write it into their log lines:

```
docker logs claimbuoy-rcm-billing-1 2>&1 | grep <trace id>
```

## Repair

```
docker start claimbuoy-rcm-<name>-1
docker logs --tail 50 claimbuoy-rcm-<name>-1
```

Every service finds its database and brokers again by itself, so nothing else needs a restart. Run the check again. If a container keeps stopping, `docker inspect --format '{{.State.OOMKilled}}' claimbuoy-rcm-<name>-1` says whether it ran out of memory.

## Stored results

```
scripts/sql.sh billing "select id, status, started_at, kafka_ms, rabbit_ms, redis_ms, search_ms from system_check order by started_at desc limit 5"
```
