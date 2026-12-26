# Claims do not leave, or nobody knows whether they arrived

Alert `batch-unknown`: a batch left more than 30 minutes ago, and the partner does not say whether it has the file.
Alert `claim-queue-old`: a batch of claims waits for more than 15 minutes before the first try has an end.
Alert `batch-arrived-late`: a partner has a file that a person marked as not sent. Its claims may be there twice.

## What people see

The claims stay at "leaves now" and cannot be sent again. The page of the batch says "asking the clearinghouse", "held" or "refused", and why. The filing limits go on counting.

## How to confirm it

1. Open the claim, then the batch under **Sent to the payer**.
2. Look at the batches of a company in the database, here of the first demo company:

```
scripts/sql.sh --tenant A edi "select id, state, code, last_answer, last_put_started_at, next_question_at from outbound_batch where state not in ('SENT', 'ABANDONED')"
```

3. `scripts/rabbit.sh depth cb.edi.send-batch` shows whether jobs wait. Many jobs that are ready and none in work mean that `edi` does not run.

## First action

| What the batch says | What to do |
|---|---|
| asking the clearinghouse | Nothing at first. The question is asked again by itself, and the file is sent again only when the answer is that it is not there. When the partner is silent for hours, follow [A partner is silent](partner-down.md). |
| no active partner | Set up the partner of this payer, then **Send again**. |
| does not accept our signature | Enter the key again on the page of the partner, then **Send again**. |
| another file under this number | **Mark as not sent**. The claims come back and leave under a new number. |
| held, the partner does not have the file | It was sent four times and never kept. Call the partner. Then **Send again**, or **Mark as not sent**. |

**Mark as not sent** works 10 minutes after the last try and asks the partner once more. No reason text replaces this answer: without it the payer could get the same claims twice.

For `batch-arrived-late`: each claim of the file has a task under **Claims, Needs a person**. Call the clearinghouse and ask it to drop one of the two files. When both went on, the payer denies the second one as a duplicate; a correction is not needed.

## How to know it is over

The batch says "sent" or "not sent", and the alert ends within two minutes. The alert about a late file ends after an hour.

## Whom to tell

The billing manager of the company, when a filing limit ends within a week. The page **Claims, Filing limit near** lists them.
