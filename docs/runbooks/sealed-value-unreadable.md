# A sealed value cannot be read

Alert `sealed-value-unreadable`: a protected value in a database or in an event could not be opened. It was changed, was moved to another row or company, or its key is missing.

## What people see

An error in place of the page or the action that needs the value. The value itself is never shown half or wrong.

## How to confirm it

```
docker logs claimbuoy-rcm-<service>-1 2>&1 | grep UnreadableValue
```

| Text | Meaning |
|---|---|
| the stored value was changed or belongs elsewhere | the bytes were changed, or copied from another row, column, company or service |
| the stored value is not a sealed one | something wrote plain text, or the value was cut |
| there is no ... key of version ... | the row is newer than the keys: `data_key` comes from an older backup than the row |
| the transit key ... was wrapped for somebody else | the key pair of the reader and the public key in `billing` do not belong together |

When many values fail at the same moment, the master key is the likely cause: `.local/secrets/master_key_<service>` is not the one with which the keys were wrapped.

## First action

1. Many values fail: put the right master key back and start the service again. Never make a new master key for a database that has data.
2. One value fails: do not write over it. Restore the row from a backup of a time when it could be read, and find out who changed it with [audit-chain-broken.md](audit-chain-broken.md) at hand.
3. A key is missing: restore `data_key` from the same backup as the rows.

## How to know it is over

The page opens again, and the alert ends 15 minutes after the last failure.

## Whom to tell

The person who is responsible for security. A single changed value is an attack until the opposite is proven.
