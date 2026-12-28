# When a payer takes money back

An insurer that made a mistake does not send a bill. It turns its first answer around in a later remittance and pays that much less. This page shows how the books follow.

## The first answer is turned around

A visit over 150.00 was paid with 80.00. Later the insurer finds that 60.00 was right. It sends the first answer again with all signs turned, and then a new answer. ClaimBuoy books both:

| Account | First answer | Taken back | New answer | Together |
|---|---|---|---|---|
| 1020 Promised by insurers | 80.00 | − 80.00 | 60.00 | 60.00 |
| 4100 Contract write-down | 50.00 | − 50.00 | 50.00 | 50.00 |
| 1200 Open at patients | 20.00 | − 20.00 | 40.00 | 40.00 |
| 1100 Open at insurers | − 150.00 | 150.00 | − 150.00 | − 150.00 |

Nothing is erased. Three entries stand below each other, and their sum is the truth.

**What is turned around is what we booked**, not what the insurer writes. If a person posted the first answer by hand, exactly that comes back.

Between the two answers the claim is *paid in part*, and its lines are open again. The new answer can stand in the same file or come weeks later. It can even stand before the reversal in the file.

## Which payment is meant

The insurer names its own number of the claim, or ours. ClaimBuoy looks for a payment with that number and the opposite amount, and takes the first of these:

1. a payment that still waits for a person. Both cancel each other, and nobody has to decide about it any more
2. the newest booked payment that was not taken back

Only what stands before the reversal can be meant: an earlier place in the same file, or an earlier file.

The figures are compared with what the insurer sent the first time.

| The figures | What happens |
|---|---|
| are the same | booked by itself |
| leave out only the part of the patient | booked by itself, with a note. Some insurers do that. |
| differ in any other way | A person chooses the payment, or writes by hand what is taken back. |
| fit no payment | It waits, and is booked by itself when that payment comes. |

## Money that no claim explains

A remittance can also change the payment as a whole. Each reason has its account:

| Reason in the file | Account | What it is |
|---|---|---|
| `WO` | 2300 Money insurers will take back | an old overpayment is taken back |
| `72` | 2300 Money insurers will take back | our refund arrived at the insurer |
| `FB` | 2310 Carried to the next remittance | the remittance ended below zero |
| `L6` | 4300 Interest | the insurer paid late |
| any other | 5100 Other adjustments of insurers | a person should look at it |

Often an insurer takes back 80.00 in one remittance but keeps the money for the next one. Then the first file says `WO` − 80.00 and the second one `WO` 80.00:

| Account | First file | Second file | Together |
|---|---|---|---|
| 1020 Promised by insurers, from the claims | − 80.00 | 140.00 | 60.00 |
| 1020 Promised by insurers, from `WO` | 80.00 | − 80.00 | 0.00 |
| 2300 Money insurers will take back | − 80.00 | 80.00 | 0.00 |

So 1020 is what the bank shows for each file, and 2300 ends at zero. When 2300 of an insurer goes above zero, it took money that it never announced, and ClaimBuoy opens a task. [What to do then](../../docs/runbooks/takeback-unknown.md).

An amount that is carried to the next remittance and does not come back within 45 days opens a task too.
