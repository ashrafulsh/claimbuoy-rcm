# How the price is computed

Before a claim is sent, ClaimBuoy knows what the payer should pay for it. Later it compares the payment with this number. So the number has to be exact to the cent, and a person has to be able to follow it.

## The steps

For one line of a claim:

1. **Contract**: the one of the practice with the payer that is valid on the date of service.
2. **Term**: the first term by priority that covers the code. A term names codes (`ZZ101`), beginnings of codes (`ZZ3*`), or all codes (`*`).
3. **Base**: what the term pays.
   - percent of a fee schedule: fee × percent × units
   - percent of the charge: charge × percent
   - fixed amount: amount × units
4. **Reduction**: lines of one claim, one day and one group are put in order by their amount, the highest first. The first is paid in full, the second and later ones at their lower percent. Two equal amounts keep the order of their lines. The reduction counts for the line and not for each unit.
5. **Rounding**: once, to the cent, half a cent goes up.
6. **Limit**: if the term says so, never more than the charge.

## An example

The contract pays 110% of the fee for `ZZ1*` and 100% for `ZZ2*`, both in group A, the second procedure at 50%, never more than the charge.

| Line | Working | Expected |
|---|---|---|
| `ZZ101`, 2 units, fee 100.00, charge 300.00 | 100.00 × 1.10 × 2 = 220.00, first in its group | 220.00 |
| `ZZ201`, 1 unit, fee 90.00, charge 120.00 | 90.00 × 0.50 = 45.00, second in its group | 45.00 |
| Claim | | **265.00** |

## Why it rounds once

A fee of 33.33 at 110% for 3 units is 109.989, so 109.99. Rounding each unit first gives 109.98, a cent too little. With a reduction to 50% the same line is 54.9945, so 54.99. Rounding before the reduction gives 55.00. A payer may round in another way: a difference of a cent or two on a line is then no underpayment.

## When there is no price

The answer is a reason and never a zero, because a zero would look like a payer who owes nothing.

| Reason | Meaning |
|---|---|
| `NO_CONTRACT` | no contract is in use on this day |
| `NO_TERM` | the contract has no term for this code |
| `NO_FEE` | the fee schedule has no fee for this code on this day |

## Which fee counts

A fee schedule can hold a code more than once: with a modifier, with a place of service, or both. The most exact fee counts: both, then the modifier, then the place, then the plain code.

## Versions

A contract that is in use never changes, and neither do the fees it uses. New terms are a new version with a first day; the version before keeps the days before that. Every price names its contract and its version, so it can be worked out again years later.
