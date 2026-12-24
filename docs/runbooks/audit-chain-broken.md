# An audit chain is broken

Alert `audit-chain-broken`: every entry of the audit trail carries the hash of the one before it. The nightly check found an entry that was changed, is missing, or does not agree with the anchors, which hold the last hash of each day outside the databases.

## What people see

Nothing. The product goes on working and new entries are written.

## How to confirm it

```
scripts/audit-verify.sh
```

It prints one line for each service and company. `BROKEN billing <company> at 1042` names the first entry that is not as it was written. Everything before it is proven, everything from it on is not.

`docker logs claimbuoy-rcm-<service>-1 2>&1 | grep 'audit chain'` shows when the nightly check saw it first.

## First action

1. Treat it as an attack until the opposite is proven. Nobody repairs or deletes rows of `audit_log`: they are the evidence.
2. Keep what there is: make a dump of the database of the service and of `insight`, and a copy of the volume `audit-anchor`.
3. Compare the entry with its copy. The copies are in `audit_copy` of the database `insight`, with service, number, time, person, action and hash. A row that differs from its copy was changed in the service.
4. A database that was restored from an older backup looks the same: its chain ends before the anchors. Then the entries after the backup are lost, and the time of the restore says so.
5. Change the passwords of the owner roles. The service itself cannot change or delete an entry, so only an owner or an administrator of the database can have done it.

## How to know it is over

After a restore from a good backup `scripts/audit-verify.sh` prints only `OK`. The service checks a broken chain again every hour, and then the alert ends.

## Whom to tell

The person who is responsible for security, at once, and the administrator of the company whose chain it is. They decide whether it has to be reported.
