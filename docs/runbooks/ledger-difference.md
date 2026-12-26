# The ledger differs from its balances

Alert `ledger-difference`: every night the service `ledger` adds up all journal lines of a company and compares them with the balances it keeps. They must be equal to the cent. They were not.

## What people see

Perhaps nothing. A balance on a screen may be too high or too low, while the list of entries behind it is right.

## How to confirm it

The log names the company, and the table keeps the result of 90 days. `--tenant` takes `A` or `B`, the two companies of the demo:

```
docker logs claimbuoy-rcm-ledger-1 2>&1 | grep 'the journal and the balances'
scripts/sql.sh --tenant A ledger "select checked_at, difference_cents, ok from ledger_check order by checked_at desc limit 5"
```

This names the balances that are wrong:

```
scripts/sql.sh --tenant A ledger "
  select coalesce(b.account_code, j.account_code) as account, coalesce(b.dim_key, j.dim_key) as key, b.balance_cents, j.cents as journal_cents
  from account_balance b
  full join (
    select account_code, balance_key(account_code, practice_id, charge_line_id, payer_id, patient_account_id) as dim_key, sum(amount_cents) as cents
    from journal_line group by 1, 2
  ) j using (account_code, dim_key)
  where coalesce(b.balance_cents, 0) <> coalesce(j.cents, 0)
  limit 50"
```

## First action

1. The journal is right. The service can only add to it, and the database refuses an entry whose sides differ. So the balance is what is wrong.
2. Find out who changed it. The service writes a balance only together with its lines, in one transaction. A difference means that somebody wrote to `account_balance` past the service, or that a backup was restored in part.
3. Tell people not to approve write-offs or refunds for the charges in the list until the balance is right.
4. An administrator of the database sets the balance to the sum of the journal, in one transaction, and writes down which rows and why.

Never repair the journal to match a balance.

## How to know it is over

The query above finds nothing. The alert ends after the next nightly check, or after a restart of `ledger`, which forgets the last result until then.

## Whom to tell

The finance manager of the company, and the person who is responsible for security, because the service itself cannot cause this.
