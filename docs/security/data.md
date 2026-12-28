# Data inventory

What ClaimBuoy keeps about people, where, and in which form. "Sealed" means encrypted with a key of the company before it reaches the database, see [keys.md](keys.md). "Index" means a keyed hash that answers only the question whether two values are equal.

Only invented people are in this repository. A member id of the demo starts with `ZZM`, which no payer uses.

## Patients

| Field | Table | Sensitive | Stored as |
|---|---|---|---|
| First and last name | `billing.patient` | yes | sealed |
| Birth date | `billing.patient` | yes | sealed |
| Last name with birth date | `billing.patient` | yes | index, for the look-up and the warning about a second record |
| Address, phone, e-mail | `billing.patient` | yes | sealed |
| Name of the person who pays for the patient | `billing.patient` | yes | sealed |
| Why somebody was registered although a person like this was known | `billing.patient` | yes, it is free text | sealed |
| Patient number | `billing.patient`, `ledger.patient_account` | no, counted for each practice | clear |
| Birth year, sex code of the claim, state | `billing.patient` | no | clear |
| Good faith estimate and its day | `billing.patient` | no | clear |
| Member id | `billing.coverage` | yes | sealed, and an index for the look-up |
| Name, birth date and sex of the person who holds the insurance | `billing.coverage` | yes | sealed |
| Payer, place in the order, relationship, days | `billing.coverage` | no | clear |
| State, amounts and codes of an eligibility answer | `billing.eligibility_check` | no name | clear |
| Member id and texts of the payer in an eligibility answer | file in `edi` | yes | sealed, `billing` reads them when a person opens the check, and that leaves an entry |
| State, number, codes, units and days of an authorization | `billing.prior_auth`, `prior_auth_line`, `prior_auth_answer` | no name | clear |
| Request to the payer and texts of its answer | file in `edi` | yes | sealed, `billing` reads the texts when a person opens the request, and that leaves an entry |
| Date of service, provider, diagnoses, codes, units and charges of a visit | `billing.encounter`, `encounter_diagnosis`, `charge_line` | no name | clear |
| Why a visit was taken back | `billing.encounter`; the audit trail says only that a reason was given | it is free text | clear |
| Amounts, payer, day of service and ids of a visit in the journal, its balances and the topic `cb.ledger.money.v1` | `ledger.journal_line`, `account_balance` | no name | clear, never changed or removed |
| Answer of a payer to one claim: claim numbers, codes and amounts | `ledger.remit_claim_posting`, `posting_exception`, `provider_adjustment` | no name | clear |
| Day, amount and number of a deposit on the bank account | `ledger.deposit` | no name | clear, never removed |
| Day of a planned visit | `billing.planned_visit` | no name | clear, removed 30 days after the day |

`ledger` holds the number of a patient and never a name. When it prints a statement it asks `billing` for the name and the address, and no other service may ask that.

## Copies of these values

| Place | What it holds | How long |
|---|---|---|
| Topic `cb.billing.patient.v1` | name, birth date and member id sealed for one patient; ids, birth year, order and days clear | the latest state of each patient and coverage, for good |
| `outbox` | the same message until it is sent | see [ADR-007](../adr/007-delivery-between-services.md) |
| Audit trail | that a name, a birth date or a member id changed, never the value | for good |
| `idempotency_key` | a keyed hash of the request; the answer holds the number and no name | 48 hours |
| Redis | state and id of today's eligibility answer of a coverage, no name | until the end of the day |
| Address line, page title and access log | nothing sensitive, because a look-up is sent in the body | |

## Who can see it

[permissions.md](permissions.md) lists the roles. A person sees only the patients of the practices given to them. One person treated in two practices has two records, because one practice must not learn about the other. Every look at a patient, at the coverages and every look-up leaves an entry in the audit trail.

## Retention

Nothing about a patient is deleted. A record that should not be used is set to "not in use". A company that runs ClaimBuoy decides how long its law and its contracts ask it to keep billing records; a job that removes them after that time does not exist yet, and neither does the merge of two records of one person.
