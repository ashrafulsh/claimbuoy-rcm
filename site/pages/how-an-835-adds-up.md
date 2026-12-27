# How an 835 adds up

An 835 is the letter that comes with a payment of an insurer. It says which claims the money is for, and why less was paid than was charged. Its amounts must agree on three levels. ClaimBuoy checks all three before a cent reaches the ledger.

## One line

Charge less all adjustments is what was paid.

| | |
|---|---|
| Charge | $100.00 |
| Agreed price is lower (group CO) | − $10.00 |
| Part of the patient (group PR) | − $10.00 |
| **Paid** | **$80.00** |

The group says who carries the difference. `CO` is written off by contract. `PR` is owed by the patient. Those two must never be mixed up: the first may not be billed to anybody.

## One claim

The charge of the claim less the adjustments of the claim and of all its lines is what was paid for the claim. The lines must also charge as much as the claim.

## The whole payment

The paid amounts of all claims less the entries at provider level are the payment that the bank shows.

| | |
|---|---|
| Claim 1 | $150.00 |
| Claim 2 | $120.00 |
| Interest the payer owes (`L6`) | + $1.25 |
| An old overpayment taken back (`WO`) | − $40.00 |
| **Payment** | **$231.25** |

In the file the entries at provider level have the opposite sign: a positive one lowers the payment. The interest above is written as `-1.25` and the takeback as `40.00`. ClaimBuoy shows them as they are in the file and names the column **Lowers the payment by**.

## When something does not agree

| Where | What happens |
|---|---|
| A line or a claim, and the whole payment agrees | The other claims go on. This one goes on with a mark, and a person posts it by hand. |
| The whole payment | Nothing goes on. Nobody can say which claim is wrong, so nobody can release it. |

## When a claim is taken back

A payer corrects a claim by taking the first answer back with all signs turned around, and then answering again. Some payers leave out the part of the patient when they do that. Then the claim does not add up, by exactly that part. ClaimBuoy looks into the first answer: when the missing amount is the part of the patient there, line by line, the claim is right and gets a note. One cent more or less, and it is held.

## The same payment twice

The same file is taken once. The same payment in a new file has another control number and looks new. ClaimBuoy compares the payer, the payee and the number of the payment, puts both side by side and asks a person. Until the answer, nothing of the second one is booked.
