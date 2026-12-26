# Partner protocol

ClaimBuoy exchanges files with a partner through a mailbox over HTTP. The simulated partner of this repository speaks it. Its contract is [payersim.yaml](../contracts/openapi/payersim.yaml).

## Calls

All paths start with the address of the mailbox, for example `http://payersim:21414/mailbox/demo`.

| Call | What it does |
|---|---|
| `PUT /in/{name}` | Hands a file to the partner. 201 with a receipt. |
| `GET /in/status?isa=000000123` or `?name=` | Asks whether the partner has a file. |
| `GET /out` | Lists the files that wait for us. |
| `GET /out/{id}` | Reads one of them. |
| `POST /out/{id}/confirm` | Says that we have stored it. The partner then stops offering it. |
| `POST /realtime` | Asks one question, a 270, a 276 or a 278, as `application/edi-x12`. The answer is in the response. |
| `POST /fhir/Claim/$submit` | Asks for an authorization with a FHIR R4 bundle, as `application/fhir+json`. The answer is in the response. |
| `POST /fhir/Claim/$inquire` | Asks what became of that request, with the same bundle. ClaimBuoy uses it once the partner has answered; until then it submits again. |

## A file can be sent again without harm

The partner knows a file by its sender, its control number (`ISA13`) and the SHA-256 of its bytes.

- The same three again: status 200 with the **first** receipt and the header `X-CB-Replayed: true`. The file is kept once, also when both calls overlap.
- The same sender and number with other bytes: status 409, `control-number-reused`.

`/in/status` answers with one of three states:

| State | Meaning | What ClaimBuoy does |
|---|---|---|
| `RECEIVED` | The partner has it. The receipt holds the SHA-256. | Compares it with its own file, then marks it as sent. |
| `RECEIVING` | A body for this mailbox is still arriving. | Waits and asks again. |
| `NOT_RECEIVED` | The partner has nothing with this number. | Sends the same stored bytes again. |

## A question that is answered at once

The answer has to be complete within 20 seconds. A partner that is slower gets the same stored bytes again from the queue, up to four times. Asking twice changes nothing at the partner. ClaimBuoy finds the answer to a question by the number in `TRN02`, never by a name, and keeps every answer as a file.

## An authorization

The rule of a payer says by which route it is asked: a 278 over `/realtime`, or a FHIR bundle. The states and the pages are the same for both.

- One request keeps one trace number for its whole life, in `TRN02` or as the identifier of the `Claim`. A partner that gets the same trace again gives the decision it has, and never makes a second one.
- "Decided later" is `HCR01` = `A4` in a 278 and `outcome` = `queued` in FHIR. ClaimBuoy then asks again every 6 hours, 60 times at most.
- A partner may put a decided 278 into the mailbox at any time. It is taken like every other file. FHIR answers are only read in the response to a question.
- An error is an `AAA` segment in a 278 and an `OperationOutcome` in FHIR, also with status 400 or 422.
- An answer of more than 1 MB, or one with more than 50 levels, is not read. An address inside an answer is never opened.

## Signature

Every call carries two headers:

```
X-CB-Timestamp: 1700000000
X-CB-Signature: v1=<hex>
```

The value is an HMAC-SHA-256 with the key of the partner over four lines: the time, the method, the path with its query, and the SHA-256 of the body in hex.

```
printf '1700000000\nGET\n/mailbox/x/out\n%s' "$(printf '' | sha256sum | cut -d' ' -f1)" |
  openssl dgst -sha256 -hmac demo-key
```

gives `275da66b4e94f6f481986c41521b5d2475bfba87b6c72077cb521b3746a64cd7`.

A wrong signature, or a time more than 5 minutes off, gets status 401. A signed call that somebody records and sends again within those 5 minutes changes nothing: reading is repeatable, a second `PUT` gets the first receipt, and a second confirm finds the file confirmed. Such a person would read the content of a file again, so a real partner has to be reached over HTTPS.

## What is checked on our side

- The sender and receiver in the envelope must be the ids of the partner. Otherwise the file is held back.
- An answer has to be complete within 30 seconds, a file within 5 minutes. Otherwise it is given up until the next round.
- The bytes of a file must have the SHA-256 that the list of files announced. Otherwise nothing is kept and nothing is confirmed.
- A file that fails does not stop the others. After two failures, or 5 minutes, the rest waits for the next round.
- Files over 50 MB are not taken.
- Offers without a usable id or hash are left out, and a round takes at most 100 files, in no fixed order.
