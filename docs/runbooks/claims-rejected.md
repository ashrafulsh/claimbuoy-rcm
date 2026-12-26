# Many claims of a batch were rejected

Alert `claim-rejects-high`: more than 20% of the claims of a batch with 20 or more came back as rejected within the last hour.

## What people see

The claims stand in **Claims, Rejected**, grouped by reason. The filing limits go on counting. [Rejected or denied](../../site/pages/rejected-or-denied.md) says what the word means.

## How to confirm it

1. Open **Claims, Rejected** for the client. One reason with many claims has one cause.
2. The same for the first demo company in the database:

```
scripts/sql.sh --tenant A billing "select reject_stage, reject_codes ->> 0 as code, count(*) from claim where reject_stage is not null and state <> 'VOIDED' group by 1, 2 order by 3 desc"
```

## First action

| Turned away at | What it means | What to do |
|---|---|---|
| Envelope | The clearinghouse took no claim of the file. | Compare our id and the id of the partner on the page of the partner with what the clearinghouse has. Then check the claims again and send them. |
| Form of the file | The clearinghouse could not read a part of the file. | Open the file from the page of the batch. The answer names the segment. This is a fault of the program or of one odd value: do not send the same claims again before it is found. |
| Front door | Each claim was turned away for a reason of its own. | Follow the link in the column **Fix**. Many claims with the same reason often share a payer id or a provider that the payer does not know. |

## How to know it is over

The alert ends an hour after the last such batch. The work is over when the view **Rejected** is empty.

## Whom to tell

The billing manager of the company, when a filing limit ends within a week.
