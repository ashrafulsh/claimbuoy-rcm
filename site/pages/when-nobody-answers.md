# When nobody answers

A claim that is turned away says so. A claim that got lost says nothing, and its filing limit goes on. So ClaimBuoy looks every hour for claims that wait too long.

## What counts as too long

The rule of the payer has three numbers. They are set on the page of the payer.

| Waits for | Usual time | Then |
|---|---|---|
| The clearinghouse says that it could read the file (999) | 24 hours | The claim gets the task "Nobody said whether the file was read" |
| A first answer about the claim (277CA) | 3 days | The task "No answer about this claim" |
| A decision, once the claim was accepted | 21 days | ClaimBuoy asks the payer by itself |
| The remittance, once the payer said that it decided | 10 days, for every payer | The task "Decided, but no remittance came" |

A task goes away by itself when the missing answer comes. A person who settles it on the phone closes it with a note, and the note stays in the history of the claim. The same silence does not make the same task again for that try.

## Ask the payer

**Ask the payer** on the page of a claim sends the question at once (276) and shows the answer (277). When the payer is slow, the question waits and is asked again, and the page follows. After four tries without an answer it says so, and at the latest after six hours.

| The page says | Meaning |
|---|---|
| At work | The payer has the claim and did not decide |
| Decided | The payer decided. The amount is what it says it paid |
| Not found | The payer does not know the claim. This makes a task: the claim has to be sent again before its limit |
| Unclear answer | The answer names no code that your code list explains |

## What an answer does not do

It never changes the state of the claim, and it books no money. Only a file from the payer does that: a payer that says "paid" and sends no remittance has not paid yet.
