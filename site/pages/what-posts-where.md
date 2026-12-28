# What posts where

A remittance that adds up is booked by itself, claim by claim. This page shows which part goes to which account, and what happens with a claim that cannot be booked.

## A simple payment

A visit over 150.00 was charged. The insurer pays 80.00, writes 50.00 down by contract and leaves 20.00 to the patient.

| Account | Debit | Credit |
|---|---|---|
| 1020 Promised by insurers | 80.00 | |
| 4100 Contract write-down | 50.00 | |
| 1200 Open at patients | 20.00 | |
| 1100 Open at insurers | | 150.00 |

The entry counts for the day of the payment. If that month is closed, it counts for the next open one.

## Every reason has one meaning

The insurer names a reason for each part that it does not pay. The company decides once what a reason means, under **Set-up, Adjustment reasons**.

| Meaning | Where it goes |
|---|---|
| Agreed price is lower | 4100 |
| Cut that the law makes | 4110 |
| Deductible, coinsurance, copay, not covered | 1200, the patient owes it |
| Denied | nowhere. It stays on 1100 until somebody wins it or gives it up. [Why](../../docs/adr/010-a-denial-books-nothing.md) |

## An adjustment for the whole claim

Some insurers adjust the claim and not its lines. The amount is spread over the lines by what they charge, in whole cents. 10.00 over lines of 150.00 and 90.00 makes 6.25 and 3.75. A cent that is left goes to the line that lost most by rounding.

## When a claim needs a person

ClaimBuoy does not guess. A claim is put aside, with the first of these reasons that is true, and all other claims of the file go on.

| Reason | What it means | What a person can do |
|---|---|---|
| Nothing to take back | The insurer takes a payment back that is not known. | Choose the payment. ClaimBuoy also books it by itself when the payment comes. |
| Takes back other figures | The payment is known, but had other figures. | Choose the payment, or post by hand |
| Claim not found | No claim of this practice and this insurer has the number. | Choose the claim. For one hour ClaimBuoy also tries again by itself. |
| Lines do not match | A line fits none of ours, or more than one. | Say which line is which, or post by hand |
| Figures do not add up | The check of the file found a wrong sum, or a part is below zero. | Post by hand |
| Charge differs | The insurer answers another amount than we charged. | Post by hand |
| Adjustment reason without a role | A reason has no meaning yet. | Give it a meaning, then try again |
| Another payer paid first | A part was paid by an insurer before this one. | Nothing yet |
| Decided before | The line has an answer. Perhaps it was paid twice. | Accept the overpayment, or post by hand |
| More than is open | More would leave the line than is open. | Accept the overpayment, or post by hand |

[When a payer takes money back](when-a-payer-takes-money-back.md) explains the first two.

When nothing was paid, and no claim of ours was found or its line was decided before, a person can also dismiss it.

Its money is booked at once, to an account of its own:

| Account | Debit | Credit |
|---|---|---|
| 1020 Promised by insurers | 80.00 | |
| 2100 Insurer money without a place | | 80.00 |

So account 1020 shows for every remittance exactly what the bank will show, on the first day, also when some claims wait.

## When a person has solved it

The page **Payments that wait** shows the claim of the insurer beside ours. A solved claim gets a second entry that empties 2100:

| Account | Debit | Credit |
|---|---|---|
| 2100 Insurer money without a place | 80.00 | |
| 4100 Contract write-down | 50.00 | |
| 1200 Open at patients | 20.00 | |
| 1100 Open at insurers | | 150.00 |

**An overpayment that is accepted** books only the payment. An adjustment that comes twice gives nothing up twice. After a second payment of 80.00, account 1100 of the claim is 80.00 below zero, which is what the insurer may take back.

**Posting by hand** has three limits: the paid parts add up to the payment of the file, no line gives up more than is open, and nothing more is given up than the file does. The note and both sets of figures stay with the claim.

## What the claim shows

| State | When |
|---|---|
| Paid | every line has an answer and none was denied |
| Paid in part | a line was denied, or has no answer yet |
| Denied | every line was denied |
| Closed | the insurer owes nothing more for the claim |

## When the money arrives

The remittance is a promise. The deposit is the money on the bank account. Both have the same number, and the page **Deposits** brings them together:

| Account | Debit | Credit |
|---|---|---|
| 1010 Bank | 80.00 | |
| 1020 Promised by insurers | | 80.00 |

After that, account 1020 of this remittance is zero. A remittance that pays nothing needs no deposit.

A deposit is matched by itself when three things fit: the number, the amount, and the days, which are at most 3 business days apart. Business days are Monday to Friday. The match is made when the deposit is written down, or within a minute after the payment was booked.

| List | What stands there |
|---|---|
| Unknown | Deposits without a payment, each with its reason. A person can choose a booked payment of the same amount. |
| Late | Payments that are booked for 4 business days or longer without a deposit. Ask the insurer, or look at the statement of the bank. |
| Matched | Deposits with their payment. **Unmatch** books the opposite entry, asks for a reason, and both sides wait again. |

After **Unmatch** a deposit is never matched by itself again, because a person has decided.

## Before a month is closed

A month cannot be closed while a claim or an entry that belongs to one of its payments still waits for a person. Its money would stay on 2100 in a month that nobody may change.
