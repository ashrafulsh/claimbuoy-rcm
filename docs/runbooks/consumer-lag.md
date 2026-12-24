# A reader falls behind

Alert `consumer-lag`: a service has more than 1,000 events of a topic to read, for 5 minutes.

## What people see

Balances, worklists and dashboards are behind by minutes. The pages say from when their numbers are.

## How to confirm it

The dashboard Brokers shows the number for each service and topic. If it falls, a large batch is being worked off, for example after an import, and nothing is wrong.

```
docker stats --no-stream claimbuoy-rcm-ledger-1 claimbuoy-rcm-insight-1 claimbuoy-rcm-postgres-1
docker logs --tail 100 claimbuoy-rcm-ledger-1
```

| What you find | Cause |
|---|---|
| the number grows and the service is stopped | nobody reads |
| `the reader waits for the database` | the database is away or full of work |
| `an event cannot be handled` again and again | one event fails; it is put aside after 4 tries, then the rest goes on |
| none of these, and the processor is busy | more comes in than one copy of the service can take |

## First action

1. Start what is stopped: `docker start claimbuoy-rcm-<service>-1`.
2. A busy database: look for the slow statement on the dashboard Services, at "Threads that wait for a database connection".
3. Too much work for one copy: a topic has 6 parts, so up to 6 copies of a service can share it.

## How to know it is over

The number is back to 0. Events were read in their order and each one had its effect once.

## Whom to tell

The people who close a day or a period: they wait until the number is 0.
