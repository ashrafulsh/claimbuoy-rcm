# A schedule failed

Alert `schedule-failed`: work that a service does by itself at fixed times failed for a company, or found no company at all.

## What people see

Nothing at first. Depending on the schedule something is missing later: a reminder, a daily number, a letter.

## How to confirm it

The alert names the service and the schedule. The log names the company:

```
docker logs claimbuoy-rcm-<service>-1 2>&1 | grep 'a schedule failed'
scripts/sql.sh --tenant none ledger "select count(*) from tenant_ref"
```

"Found no tenant" means that the service knows no active company. It learns them from the topic `cb.billing.reference.v1`.

## First action

1. No company known: see [outbox-stuck.md](outbox-stuck.md) for `billing` and [consumer-lag.md](consumer-lag.md) for the service. On a new installation start the demo people once more with `scripts/seed.sh people`, which announces the companies again.
2. One company fails: the other companies were served. Repair what the log names. The schedule runs again at its next time and does what is left.

## How to know it is over

The next run leaves no new line in the log, and the alert ends 15 minutes after the last failure.

## Whom to tell

The administrator of the company whose work is late.
