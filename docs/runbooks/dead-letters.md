# A message was put aside

Alert `dead-letters`: a service gave up on a message, and nobody has decided about it for 5 minutes.

## What people see

One claim, patient or practice is not up to date in another part of the system. Later changes of the same entry wait behind the first one, everything else goes on. For a job, for example a letter or a file, the work was not done.

## How to confirm it

Sign in as a platform operator and open `http://localhost:21400/platform/dead-letters`. Each entry names the service, the topic or queue, the kind of message, how often it was tried and the reason. The content is never shown, because it may name a patient.

| Reason | Meaning |
|---|---|
| the name of an error, for example `DataIntegrityViolationException` | the service failed each time; its log has the details |
| The worker failed each time. | the job failed as often as its queue allows; the log of the service has the details |
| The dead letter topic does not hold this event any more. | the event is older than 45 days, so it cannot be replayed; make the change again and press **Discard** |
| a sentence | the message was refused at once: unknown kind or version, or it belongs to another company |
| no reason, 0 tries | it only waits behind an earlier message of the same entry |

The log of the service, with the id from the details:

```
docker logs claimbuoy-rcm-ledger-1 2>&1 | grep <message id>
```

## First action

1. Repair the cause: a service that was away, a wrong setting, a fault that a new version repairs.
2. Press **Replay**. For an event everything of the same entry follows in its first order. A replay can be repeated without harm: what was handled before has no second effect.
3. If the message must never be handled, press **Discard** and write why. The change it carried is then missing in that service for good, so correct the entry there first.

A replay that fails again leaves the entry in the list with one more try.

## How to know it is over

The page says "Every message was handled", and the alert ends within a minute.

## Whom to tell

Before a discard: the person who made the change, because it will be missing in one place. If a message was refused because it belongs to another company, tell the person responsible for security. That must never happen by itself.
