# Security

## Report a problem

Use **Report a vulnerability** on the Security tab of this repository. The report stays private until there is a fix. Please do not open a public issue.

Say which commit you looked at, what you did, and what you could see or change that you should not have been able to. A request or a file that shows it helps most.

## What counts

The latest release and the `dev` branch. `payersim` plays an outside company for tests and demonstrations and is not meant to face a network; a finding there counts if it reaches one of the other five services.

## Data and logins

Every person, payer, code and amount in this repository is invented. `scripts/secrets.sh` makes random passwords in `.local/secrets`, which git ignores. Nothing here is a working credential.
