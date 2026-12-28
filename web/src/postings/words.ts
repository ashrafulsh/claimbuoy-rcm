import type { DepositProblem, PostingReason, PostingSolution } from '../../target/generated/ledger'
import type { StateMap } from '../ui'

export const REASONS: Record<PostingReason, { title: string; meaning: string }> = {
  REVERSAL: { title: 'Takes an earlier payment back', meaning: 'The payer takes back what it decided before. Try again, or choose the payment that is meant.' },
  REVERSAL_DIFFERS: { title: 'Takes back other figures', meaning: 'The payer takes back an earlier payment with other figures than it had. Choose the payment that is meant, or write by hand what is taken back.' },
  REVERSAL_WITHOUT_ORIGINAL: { title: 'Nothing to take back', meaning: 'No earlier payment fits what the payer takes back. It is booked by itself when that payment comes.' },
  CLAIM_NOT_FOUND: { title: 'Claim not found', meaning: 'No claim of this practice has the number in the file. Choose the claim that is meant.' },
  LINE_NOT_FOUND: { title: 'Lines do not match', meaning: 'The lines of the file are not the lines of our claim. Say which line is which.' },
  HELD_BY_CHECK: { title: 'Figures do not add up', meaning: 'The figures of the payer do not add up for this claim. Write by hand what was decided.' },
  CHARGE_DIFFERS: { title: 'Charge differs', meaning: 'The payer decided on another charge than ours. Write by hand what counts.' },
  UNMAPPED_CODE: { title: 'Adjustment reason without a role', meaning: 'The payer gives a reason that has no role yet. Give it a role, then try again.' },
  PRIOR_PAYER: { title: 'Another payer paid first', meaning: 'The file counts on the payment of another payer. This cannot be booked here yet, so the money stays without a place.' },
  ALREADY_DECIDED: { title: 'Decided before', meaning: 'An earlier payment has already decided a line of this claim.' },
  WOULD_OVERPAY: { title: 'More than is open', meaning: 'The payment and its adjustments are more than what is still open for the claim.' },
  PROVIDER_LEVEL: { title: 'Entry of the provider level', meaning: 'The payer changed the payment as a whole, not one claim. It is booked by itself within minutes.' },
}

export const SOLUTIONS: Record<PostingSolution, string> = {
  CLAIM_CHOSEN: 'The claim was chosen',
  LINES_CHOSEN: 'The lines were chosen',
  ORIGINAL_CHOSEN: 'The payment was chosen',
  RETRIED: 'It was tried again',
  OVERPAYMENT_ACCEPTED: 'The overpayment was accepted',
  POSTED_BY_HAND: 'It was posted by hand',
  DISMISSED: 'It was dismissed',
  CANCELLED: 'It cancelled itself with the payment it takes back',
  MOVED: 'It was booked as an entry of the provider level',
}

export const STATES: StateMap = {
  OPEN: { word: 'waits for a person', tone: 'attention' },
  SOLVED: { word: 'solved', tone: 'good' },
}

export const PROBLEMS: Record<DepositProblem, { title: string; meaning: string }> = {
  NO_PAYMENT: { title: 'No payment has this number', meaning: 'No payer has sent a payment with this number yet. It is matched by itself when the payment comes.' },
  OTHER_AMOUNT: { title: 'The amount differs', meaning: 'A payment has this number, but another amount.' },
  HAS_DEPOSIT: { title: 'The payment has a deposit', meaning: 'The payment with this number and amount has another deposit already.' },
  NOT_POSTED: { title: 'The payment is not booked yet', meaning: 'The payment is known and the ledger still works on it. The deposit is matched by itself after that.' },
  CHOICE: { title: 'A person has to choose', meaning: 'The number and the amount fit, but the days are more than 3 business days apart, or more than one pair fits.' },
  TAKEN_BACK: { title: 'It was unmatched', meaning: 'A person took the match back, so it is not matched by itself any more.' },
}
