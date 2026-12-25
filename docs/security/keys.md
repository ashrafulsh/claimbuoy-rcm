# Audit trail and keys

What stands here protects against a person who can read or change a database, a backup or a broker, but not the running services and their secret files.

## The audit trail

Every write, every denied request, every sign-in and sign-out, and every reading of a key leaves an entry in `audit_log` of the service that did it, in the same transaction. If the entry cannot be written, the change is not made and the answer is not sent.

An entry says who, with which roles, from which address, what, on which record, with which result, and what changed. For names of persons, e-mail addresses, passwords and tax ids it holds only the name of the field. Names of companies and practices, and user names, are in the entries as text.

Entries of one company in one service form a chain. Each has a number without gaps and the hash `SHA-256(hash before || entry as JSON)`. A changed, missing, moved or added entry breaks the chain. The service itself may only add entries.

Somebody who owns the database could write a whole chain anew. Two things outside it stop that:

- `insight` keeps a copy of every entry without its details in `audit_copy`. The entry comes as an event. What came first stays.
- Once a day `insight` writes the last hash of every chain to a file `<date>.json` in the volume `audit-anchor`. The other services can only read the volume. A file is never replaced.

Every service checks its own chains once a day against all these files, and `cb_audit_chain_ok` becomes 0 when one is broken ([runbook](../runbooks/audit-chain-broken.md)). `scripts/audit-verify.sh` does the same at once for all four databases and also compares them with the copy.

**Limits.** Entries of the last hours that are in no copy and in no file yet can be cut off unseen by the owner of the database. A person who controls the database of a service, the database of `insight` and the volume can change everything. In production the volume belongs on storage that does not allow changes. A person who can write to the broker as one of the services can send false entries to the copy. That can make a whole chain look broken, but never a broken one look whole. In the profile `core` there is no `insight`, so there are no copies and no anchors, and the check says so. When Redis restarts, a sign-out that was not taken yet is lost.

## Keys

| Key | Where | What for |
|---|---|---|
| Master key, one per service | secret file `master_key_<service>`, 32 random bytes | wraps the data keys of this service |
| Data keys, four per company and service | table `data_key`, wrapped with the master key | `field`: columns. `file`: raw files. `transit`: names in events. `blind`: searching without reading |
| Key pair of `ledger` and `insight`, RSA 3072 | private key: secret file of the reader. Public key: secret file of `billing` | hands the `transit` key of `billing` to these two only |

No service can read the keys of another. A service without its master key starts, says which file it wants, and does not become ready. An opened key is used for at most 10 minutes and then read again. The old one is dropped when the next key is opened. Opened keys are never in Redis, in a log or in an event.

**A database backup without the master keys cannot be read.** Keep the secret files apart from the backups, and keep both.

## Sealed columns

A value is sealed with AES-256-GCM and a fresh random nonce. Service, table, column and id of the row are part of the seal, so a value that is copied to another row does not open. The bytes are: format (1), version of the key (4), nonce (12), text, tag (16).

Such a value is shown as `[sealed]` wherever a program prints it by mistake. A value that does not open is an error with an alert ([runbook](../runbooks/sealed-value-unreadable.md)) and is never replaced or shown in part.

## Searching for a sealed value

Next to a sealed column that people search there is a blind index: HMAC-SHA-256 of the value with the `blind` key of the company. Before that, capitals, spaces and forms of the same letter are made equal, so `Smith`, `SMITH ` and `smith` are found together.

It shows one thing to a reader of the database: which rows of a company hold the same value. It shows nothing across companies, because each has a key of its own. Only exact matches can be found.

## Names in events

An event that needs a name carries it in `payload.sealed`, sealed with the `transit` key of the company. `ledger` and `insight` ask `billing` for the key. The answer is wrapped for the public key that `billing` has for the caller. The public key never comes with the request, so a stolen internal token alone opens nothing. Every reading of the key is in the audit trail.

## A new version of a field key

As the owner of the database, for one company:

```sql
begin;
set local app.tenant_id = '<company>';
update data_key set state = 'RETIRING' where purpose = 'field' and state = 'ACTIVE';
commit;
```

Within an hour the service makes the next version, seals new values with it, and rewrites the old rows 500 at a time. It can be stopped at any moment and goes on where it was. `cb_key_rows_pending` counts the rows that are left. When none is left the old key becomes `RETIRED` and the trail gets an entry `KEY_ROTATED`. A retired key is kept, because backups need it. Companies that are suspended wait until they are active again.

The `blind` key cannot be changed this way: it needs a second column that is filled first.
