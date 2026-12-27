# ADR-010: A denial books nothing

Date: 2026-12-27. State: accepted.

## Context

A payer answers a claim line in parts: paid, written down by contract, owed by the patient, denied. The first three move money between accounts. A denied amount is different. It may still be won with a correction or an appeal, and until then nobody has agreed to lose it. Some systems write a denied amount off on the day it arrives. Then the balances look clean, and money that could be won disappears from sight.

## Decision

**A denied amount stays on 1100, open at the insurer. No entry is made for it.** The claim gets the state *denied*, or *paid in part*, and keeps the codes of the denial on its lines. A fully denied claim leaves no entry at all, and the row of the remittance says `NO_MONEY`.

The amount leaves 1100 only by something that somebody did: a later payment, a write-off with a reason, or a transfer to the patient that the payer named.

An answer that is not understood is never booked by halves. The whole claim waits for a person, and only its cash is booked, on 2100, so that the remittance agrees with the bank on the first day.

## Alternatives

**An account of its own for denied amounts.** The balance of a line would then stand in two places, and every question "what does this insurer still owe?" would have to add them.

**Writing it off at once and taking that back after an appeal.** Two entries for something that has not happened, and a month that shows a loss which was none.

## Consequences

- 1100 includes amounts that will never be paid. Reports have to show the denied part beside the balance.
- A second answer to the same line is not booked by itself, because the line has a decision. A person sees it as *already decided*.
