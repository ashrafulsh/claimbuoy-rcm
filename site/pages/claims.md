# Life of a claim

A claim is made by itself when a visit is made final and a payer covers it. From then on one line shows where it is: scrubbed, sent, accepted, answered, posted. Next to it stand the days that are left until the payer takes it no more.

## From the visit to the payer

```mermaid
stateDiagram-v2
  [*] --> READY: visit final, no rule stops it
  [*] --> SCRUB_FAILED: a rule stops it
  SCRUB_FAILED --> READY: repaired
  READY --> QUEUED: a person submits it
  QUEUED --> SUBMITTED: the clearinghouse has the file
  QUEUED --> READY: the batch did not go out
  QUEUED --> SCRUB_FAILED: left out of the file
  SUBMITTED --> ACCEPTED_BY_CLEARINGHOUSE: taken in, no payer number yet
  SUBMITTED --> ACCEPTED_BY_PAYER: the payer has it
  ACCEPTED_BY_CLEARINGHOUSE --> ACCEPTED_BY_PAYER: the payer has it
  SUBMITTED --> REJECTED: turned away
  ACCEPTED_BY_CLEARINGHOUSE --> REJECTED: turned away
  REJECTED --> READY: corrected and checked again
```

A biller opens **Claims**, chooses from the claims that are ready, and presses **Submit**. The claims become one batch for each payer. Each batch leaves as one 837 file and has a page of its own that follows it.

A claim that cannot be written into the file, for example because of a forbidden character in an address, is left out and comes back with the reason. The others leave.

## What is sent does not change

The content of a claim is frozen when it is submitted, and so are its number and its lines. When somebody corrects the patient or the coverage later, the claim says that the record changed since. The payer still has what was sent.

Each submission carries a number of its own with 17 characters. The payer sends it back with every answer, and so the answer finds the claim.

## Sent once, also when something breaks

The time between "the file left" and "we wrote down that it left" cannot be made zero. ClaimBuoy treats it like this:

| What happened | What ClaimBuoy does |
|---|---|
| The service stopped while it built the file | It builds it again. Nothing left. |
| The service stopped, or the line broke, after the file left | The batch becomes "asking the clearinghouse". It asks for the number of the file before it sends anything. |
| The clearinghouse has the file, and it is the same one | The batch is sent. |
| The clearinghouse does not have it | The same file goes out again under the same number, three more times at the most. |
| The clearinghouse has another file under this number, or refuses ours | The batch waits for a person. |

Two workers never hold one batch. Each takes it for two minutes, and one that comes back later changes nothing.

A person can **mark a batch as not sent** 10 minutes after the last try. The clearinghouse is asked once more, and without its answer the claims stay where they are. For three days after that ClaimBuoy goes on asking about the number. When the file arrives after all, every claim of it gets a task.

## Corrections

After the payer decided, a claim can go out again as a correction, or be taken back. Which one is possible depends on what the payer said and on its rules: some take no corrected claims, and then an appeal is the way.

A correction that does not reach the payer changes nothing about its decision. The claim keeps its state and gets a task that says what happened.

## Filing limits

Every payer has a time in which it takes a claim, counted from the date of service, and another one for corrections. **Filing limit near** lists what ends within 30 days. The limit is met when the payer says that it has the claim, not when the claim is sent. [Rejected or denied](rejected-or-denied.md) says why.
