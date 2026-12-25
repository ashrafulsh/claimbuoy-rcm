# A partner is silent or a file is held back

Alert `partner-silent`: a partner in use did not answer for more than 10 minutes.
Alert `file-quarantined`: a file from a partner waits in quarantine for more than an hour, in either direction. A file counts for a week, so the alert ends by itself when a file is left on purpose.

## What people see

Claims stay unsent and payments do not come in. The page **Partners** shows the last contact and what went wrong since then. The page **Files** shows what is held back and why.

## How to confirm it

1. Open **Partners**, choose the partner, press **Test**. It says how long the answer took, or what is wrong.
2. Look at the partners of a company in the database, here of the first demo company:

```
scripts/sql.sh --tenant A edi "select name, last_contact_at, trouble from partner"
scripts/sql.sh --tenant A edi "select id, partner_file_name, reason, received_at from raw_file where state = 'QUARANTINED'"
```

## First action

| What it says | What to do |
|---|---|
| cannot be reached, or answered with 5xx | The partner is down. Nothing is lost: files wait on both sides and go out when it is back. Ask the partner when that will be. |
| refused with 401 | The key or the clock is wrong. Compare the time of this machine first, then enter the key again on the page of the partner. |
| refused with 404 | The address of the mailbox changed. |
| not on the list of allowed partners | The installation has to allow the host in `PARTNER_ORIGINS` of `edi`. |

For a file that is held back:

| Reason | What to do |
|---|---|
| Number used before | Ask the partner whether both files are real. If so, release the second one. |
| Cannot be read | Ask the partner to send the file again. |
| Not from this partner | Compare the ids in the envelope with the page of the partner. |
| Larger than 50 MB, or too many parts | Ask the partner to split it. |
| Reading failed | It was tried again by itself, up to three times. Release it once. If it comes back, look for the file id in the log of `edi`. |
| Refused by the partner | The partner holds another file under the same number, or refused ours for good. Talk to the partner. |

Pause a partner that is gone for good, or the alert stays.

## How to know it is over

The last contact is fresh, no trouble is shown, and the alert ends within two minutes.

## Whom to tell

The billing manager of the company, when claims or payments are late by more than a day.
