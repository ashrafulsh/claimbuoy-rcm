# Charges

A visit becomes money here. A coder writes what was done and why, ClaimBuoy says what stands out, and a final visit is frozen, so that the claim and the ledger stand on the same facts.

## From open to final

| State | What can happen |
|---|---|
| open | everything can be changed |
| final | nothing can be changed; it can be taken back |
| taken back | nothing; its charges are gone and the reason stays |

A visit can be made final when it has a provider, a date of service that is not in the future and not older than three years, 1 to 12 diagnoses and 1 to 50 lines. Each line needs a code that is valid on that date, 1 to 9,999 units, a charge, and 1 to 4 of the diagnoses. The page names everything that is missing at once.

Making it final locks the lines, uses the units of a prior authorization, and tells the other services, all in one step. The database refuses a later change, whoever asks for it.

## Writing the lines

The whole form works by keyboard. Typing a code or a word searches the lists that are valid on the date of service. An empty code field offers what this provider used most in the last 90 days. **Enter** goes to the next line and adds one after the last.

The charge comes from the price list of the practice and follows the units. Another amount can be typed. It is kept, it is marked, and it leaves an entry in the audit trail. A price list is loaded under **Setup, Fee schedules**, with "What a practice charges".

## Notes

The notes beside the lines say what a payer may stumble over: a code or diagnosis that is not valid on the date, a line that charges nothing, more units than are usually paid, two codes that need a modifier or are not paid together, and an authorization that is missing, ended or too small. They inform and block nothing. Only what is listed above blocks a final visit.

The charge follows the price list of the practice until somebody types another one. When the code, the modifiers, the units, the place or the day change, a listed charge goes away until the new one is known, so the price of one code is never saved with another.

## Taking a visit back

A coder can take back a visit alone on the day it was made final, counted in the time zone of the practice. After that day a billing manager has to agree, and that cannot be the person who asked. Units of an authorization come back.

A final visit is not opened again when a line is missing. A **late charge** is a visit of its own that points to the first one.

## Loading a file

Visits can come from a file with up to 5,000 rows, one for each line:

```csv
practice,patient_number,provider_npi,service_date,diagnoses,code,modifiers,units,charge
QFP,P00000012,9000000015,2026-07-31,ZZD01 ZZD02,ZZ101,25,1,150.00
```

The rows of one patient, provider and day become one open visit at place of service 11, an office. A line points to the diagnoses of its own row, 4 at most. A wrong row is named with its number, and its whole visit is left out; the others are added. A visit that a file brought before is left as it is, so the same file can be loaded twice without harm.
