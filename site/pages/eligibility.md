# Eligibility

Before a visit the front desk asks the payer: is this coverage active, and what will the patient owe? The answer comes in seconds for one person, and overnight for the visits of the next days.

## One check

1. The front desk opens the coverage of a patient and presses **Check**.
2. ClaimBuoy writes the question, an X12 270, and sends it to the partner who exchanges files with this payer.
3. The payer answers with an X12 271. The page shows the state, the copayment, the share of the patient and what is left of the deductible.

The desk never waits longer than 20 seconds. After that the page says that the payer is slow, and the same question goes to a queue. The page looks for the answer every five seconds, for two minutes. Nobody has to stay there: the answer is on the page of the coverage later.

## What an answer can say

| Shown | Meaning |
|---|---|
| active | the payer says so for this day and this type of service |
| not active | the payer says that the coverage does not count on this day |
| person not found | the payer does not know the member id, the name or the birth date |
| question refused | the payer names a reason, and its code is shown |
| unclear answer | the answer says neither active nor not active, or it cannot be read with certainty |
| waiting | the payer was slow and is asked again |
| no answer | all tries are used up, or no partner exchanges files with this payer |

An unclear answer is never shown as active. If a payer answers about another type of service than the one that was asked about, that is unclear too.

An entry with a code that ClaimBuoy does not know stays in the list "All entries of the answer". Nothing of an answer is dropped without a word.

## When the answer differs from the record

The payer may have ended the coverage, or may know the person under another member id. The page then shows the difference and a button **Apply to the coverage**. Nothing changes until a person presses it, and it is refused if the coverage was changed after the check.

## Planned visits

A planned visit is a patient, a coverage and a day. It is not an appointment book. The front desk adds one on the page of the coverage, or loads a file with up to 5,000 lines:

```csv
practice,patient_number,visit_date
QFP,P00000012,2026-07-31
```

The coverage is the first one that is valid on the day. Lines that cannot be used are listed with their number and the reason, the others are planned. The same file can be loaded twice without harm.

Each night at one o'clock, in the time zone of the practice, the coverages for the visits of the next three days are checked if they have no answer from the last three days. One run asks one payer about at most 500 coverages.

The page **Eligibility** lists the visits of a day, those with a problem first.

## One question, one answer

Every question has a number of its own, and the payer sends it back with the answer. The number decides whose answer it is, never the name. Two people who press **Check** at the same moment ask the payer once. A second answer to the same question is kept with the files and changes nothing.

An answer counts for the rest of the day. **Check again** asks the payer once more.
