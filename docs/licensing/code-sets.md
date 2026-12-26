# Code lists

Procedure codes, diagnosis codes, adjustment reasons and most other code lists of the health care trade belong to somebody. This repository holds none of them. Every code in the seeds, tests and pictures is invented and starts with `Z`.

A company that uses the product loads the lists it has a licence for.

## Load a list

1. **Setup, Code lists, Add code list.** Say what the list holds, its version, its first day and where it comes from. Tick that your organization holds the licence and leave your name. Without the tick the list is not made. Your name and the time stay with the list and in the audit trail.
2. **Load the file.** CSV in UTF-8, up to 200 MB, with exactly this first line:

| List | First line |
|---|---|
| codes with a text | `code,description,effective_from,effective_to` |
| claim status categories | `code,description,effective_from,effective_to,role` |
| pairs that may not be billed together | `column_one,column_two,modifier_allowed,effective_from,effective_to` |
| most units | `code,max_units,basis` |

Days are written `2026-01-31`. An empty `effective_to` means no end, and the last day counts. `modifier_allowed` is `1` or `0`, `basis` is `LINE` or `DAY`.

`role` says what a category means for a claim: `ACCEPTED`, `REJECTED`, `PENDING` or `FINALIZED`. ClaimBuoy moves a claim by this word and never by the code itself. An answer with a category that no list explains changes nothing and gives a person a task.

Every row is checked. If one is wrong, nothing of the file is kept, and the page shows the first 100 wrong rows.

3. **Use this list.** Until then nobody finds its codes. The list serves dates of service from its first day on, and the list before it stays for the days before.

A load that breaks off can be started again on the same list. What it left behind is removed after a day.

## The test that holds this line

`InventedCodesTest` reads every text file of the repository. It fails on something that looks like a real procedure code near the words "code" or "procedure", on anything that looks like a diagnosis code, and on a code in the seeds that has not one of our shapes.
