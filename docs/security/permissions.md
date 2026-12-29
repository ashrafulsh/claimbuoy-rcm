# Roles and permissions

The table is a copy of [permissions.yaml](../../contracts/permissions.yaml). A test compares the two, so change both together. A permission is written as `<row>.<action>`, for example `claim.write`. Every address of an API names the one it needs with `x-permission` in its [contract](../../contracts/openapi), and the service reads that name when a call comes in.

| Permission | FRONT_DESK | CODER | BILLER | POSTER | BILLING_MANAGER | FINANCE_MANAGER | TENANT_ADMIN | AUDITOR | PLATFORM_ADMIN |
|---|---|---|---|---|---|---|---|---|---|
| patient | read, write | read | read | read | read | read | - | read | - |
| coverage | read, write | read | read, write | read | read | - | - | read | - |
| eligibility | read, write | read | read, write | read | read | - | - | read | - |
| priorauth | read, write | read | read, write | - | read, write | - | - | read | - |
| encounter | read | read, write | read | read | read | - | - | read | - |
| encounter.void | - | read, write | - | - | read, write, approve | - | - | - | - |
| charge | read | read, write | read | read | read | - | - | read | - |
| scrub.finding | - | read, write | read, write | - | read, write | - | - | read | - |
| scrub.rule | - | read | read | - | read, write, approve | - | - | read | - |
| claim | read | read | read, write | read | read, write | read | - | read | - |
| contract | - | - | read | read | read, write | read | - | read | - |
| feeschedule | - | - | read | read | read, write | read | - | read | - |
| reference | read | read | read | read | read, write | read | read, write | read | - |
| edi.file | - | - | read | read | read | - | read, write | read | - |
| edi.partner | - | - | read | read | read | - | read, write | read | - |
| remittance | - | - | read | read, write | read | read | - | read | - |
| posting | - | - | read | read, write | read | read | - | read | - |
| unpost | - | - | - | read, write | read, write, approve | read, write, approve | - | read | - |
| denial | - | - | read, write | - | read, write | - | - | read | - |
| appeal | - | - | read, write | - | read, write | - | - | read | - |
| underpayment | - | - | read, write | - | read, write | read | - | read | - |
| patientbilling | read, write | - | read | read, write | read, write | read | - | read | - |
| payment | read, write | - | - | read, write | read | read | - | read | - |
| writeoff | - | - | read, write | read, write | read, write, approve | read, write, approve | - | read | - |
| refund | - | - | - | read, write | - | read, write, approve | - | read | - |
| period | - | - | - | - | - | read, write, approve | - | read | - |
| kpi | - | - | read | read | read | read | - | read | - |
| dashboard | read, write | read, write | read, write | read, write | read, write | read, write | read, write | read, write | - |
| dashboard.admin | - | - | - | - | read, write, approve | - | - | - | - |
| export | - | - | read | read | read | read | - | read | - |
| user | - | - | - | - | read | - | read, write | read | - |
| practice | - | - | - | - | read | - | read, write | read | - |
| audit | - | - | - | - | - | read | read | read | - |
| tenant | - | - | - | - | - | - | - | - | read, write |
| platform.queue | - | - | - | - | - | - | - | - | read, write |

## Limits

A `BILLING_MANAGER` approves a write-off of up to 500 dollars. Everything above goes to a `FINANCE_MANAGER`. The same limit counts when somebody posts by hand and gives up more than the file does, and when a takeback that nobody can explain is accepted as a cost.

An unpost needs a second person above 1,000 dollars, and always for a whole payment. Nobody decides about their own question: the program refuses it, and the database too.

## Second factor

`POSTER`, `BILLING_MANAGER`, `FINANCE_MANAGER`, `TENANT_ADMIN` and `PLATFORM_ADMIN` sign in with a password and a one-time code. An approval also needs a sign-in of the last 10 minutes.

## Roles that one person may not hold together

| One | Other | Why |
|---|---|---|
| POSTER | FINANCE_MANAGER | Whoever posts money may not approve its write-off or refund |
| BILLER | FINANCE_MANAGER | Whoever asks for a write-off may not approve it |
| TENANT_ADMIN | FRONT_DESK, BILLER, POSTER, BILLING_MANAGER, FINANCE_MANAGER | Whoever opens accounts may not work with claims or money |
| AUDITOR | every other role | Whoever checks the work may not do it |
| PLATFORM_ADMIN | every other role | Whoever runs the platform sees no tenant |
