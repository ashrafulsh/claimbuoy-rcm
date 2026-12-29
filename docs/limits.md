# Limits

What ClaimBuoy does not do, so that nobody has to find out by surprise.

## Prior authorization

- **No clinical documents.** A payer that asks for records gets them outside of ClaimBuoy. There is no 275 and no FHIR attachment.
- **No diagnosis in the request.** Payers that decide by diagnosis will ask back or deny.
- **No questionnaires, and no look-up of the rules of a payer.** The codes that need an authorization are a list on the rule of the payer, and a person keeps it.
- **The place of a service is always the office** (`11`) in a 278.
- **FHIR answers are fetched, not received.** A payer that wants to call us when it has decided cannot. We ask every 6 hours.
- **The FHIR route has the shape of the Da Vinci PAS guide and is not certified.** It was tried with the simulator of this repository only.
- A change or a withdrawal is not sent to the payer. "Cancel" only stops the use of an authorization here.

## Charges

- **ClaimBuoy does not choose a code.** It says what stands out about the ones that a person chose.
- **Charges come by hand or from a CSV file.** There is no HL7 or FHIR import from a health record.
- A file holds one visit for a patient, provider and day. A second visit on the same day is written by hand.
- A request to take a visit back can be agreed to, not refused or withdrawn. Until somebody agrees, the visit stays final.

## Claim check

- **The rules that come with the program are a beginning.** They hold no knowledge about a real payer.
- A rule compares and counts. It cannot add up amounts or look at other claims, apart from the ready check for the same service on another visit of the day.
- The test of a draft takes the newest 5,000 final visits as they are now, with the authorizations and code lists of today.
- A newer release does not change the rules of a company that has some already.
- An error that was accepted stays accepted when only the birth date of the patient is corrected, because the age is not part of what is compared.
- A visit is checked again when it is saved. A change at the patient, the coverage or the payer is seen at the next check; the page says when the last one was.

## Claims

- **Professional claims only.** There is no 837I for hospitals and no 837D for dentists.
- A batch holds claims of one practice, 5,000 at the most.
- **Sending once needs a partner that answers for its files.** When it is silent for days nobody can say whether a batch arrived, and its claims wait until it answers. Nobody can overrule that by hand.
- One partner takes the claims of a payer. There is no second way out when it is down.
- All claims that are ready are sent 5,000 at a time.
- A claim names one authorization number. When its lines used several, the one of the first line goes.
- Visits that were made final before claims existed have none, and neither has a visit whose insurance was written down later. Take the visit back and write it again.
- A coverage with a claim keeps its payer and its place in the order, and while the claim is at the payer its member number too. A new number begins with a new coverage.

## Answers to claims

- **Only what is in the answer moves a claim.** A file of answers that names no claim of ours is kept and shown under **Files**, and changes nothing.
- When a whole file is sent back, each of its claims is checked again before it can leave again.
- A 277 that asks for more information is not understood.
- **What a payer says about a claim is a word, not a decision.** The answer to a 276 is shown and can make a task. Only a remittance decides a claim and moves money.
- Only an answer inside the response to a question counts. A 277 with the answer to a 276 that comes by mailbox is kept and shown under **Files**.
- When a payer answers one question with several claims, the answer with the newest day is shown.
- When a clearinghouse refuses a whole batch in a 277CA and names no claim, the claims stay sent. The silence after them makes the task.
- Silence is looked for once an hour. Each reason makes one task for each try of a claim: a task that a person closed does not come back for the same silence.

## Remittances

- **A payment whose total does not add up cannot be released, by anybody.** Nobody can say which of its claims is wrong. The payer has to send a corrected file.
- Two payments with the same payer, payee and number wait for a person, also when the payer really used one number twice.
- When a payer takes a claim back and leaves out the part of the patient, the missing amount is looked for in the first answer to that claim. Without that answer the claim is held.
- A claim with more than 200 lines or 1,000 adjustments is kept with its totals only and is held.
- Saying whose payment it is needs two roles: one that may change partners and one that may read remittances. A company administrator alone cannot see such a payment.
- The amount in the search is the exact payment, not a range.

## Posting

- Answers of a second insurer are put aside, and nobody can solve them, until ClaimBuoy can book them. Their money is on 2100.
- A takeback of a payment that never was in ClaimBuoy waits on 2100, until two people accept it as a cost.
- An amount that is carried to the next remittance is found by the number of the payment, else by the same amount. When it comes back in parts, it stays open.
- **Nobody can give up more by hand than the file does, without a second person.** Up to 500.00 a billing manager agrees, above that a finance manager.
- A claim that is put aside because its number is not known is tried again every minute for one hour. After that a person chooses the claim.
- A search for a claim that is meant shows 20 claims at most, and only those to the insurer that paid.
- **A posting is undone from the newest to the oldest.** What was posted later on the same line has to go first, and the page names its payment.
- A payment that was unposted as a whole cannot be posted again.
- Amounts that were moved to the patient or to the next insurer, and came back because a posting was undone, are moved again by a person.
- The person who asks cannot take the question back. A second person refuses it.
- The number of a claim finds the claim only for the insurer that it was sent to.
- A remittance without lines, only with totals of the claim, is put aside.
- **A deposit is matched by itself only when number and amount are equal and the days are at most 3 business days apart.** Business days are Monday to Friday; there is no calendar of holidays.
- One deposit belongs to one payment. A sum at the bank that covers several payments cannot be split.
- A deposit that was typed wrongly cannot be removed. It stays under **Unknown** and moves no money.
- There is no connection to a bank. Deposits come by hand or from a CSV file.
- More than 100 claims of one remittance that break the program stop the job. That many point to a fault of ours.

## Ledger

- **One currency, and no export to a general ledger product.**
- **Nobody can write a free entry.** Every entry comes from something that happened in ClaimBuoy.
- A visit that got money between the question and the message about taking it back stays booked. The message waits among those that could not be handled, and a person decides.
- A month of one practice is closed, not a single day and not a year.
- The nightly comparison reads the whole journal of a company at once.

## Partners

- Sending a file once needs the promise of the partner that the same file gets the first receipt. A real clearinghouse without this promise needs a rule of its own.
- The payers, the partner and all people of the demo are invented. ClaimBuoy was not tried with a real clearinghouse.
