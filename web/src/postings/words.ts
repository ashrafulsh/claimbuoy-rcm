import type { ApprovalKind, ApprovalState, ClaimPostingRole, ClaimPostingState, DepositProblem, LedgerTaskKind, LedgerTaskState, PostingReason, PostingSolution, ProviderAdjustmentState } from '../../target/generated/ledger'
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
  UNPOSTED: { title: 'Posting undone', meaning: 'A person took the posting back. The payment is there and waits to be posted right.' },
}

export const SOLUTIONS: Record<PostingSolution, string> = {
  CLAIM_CHOSEN: 'The claim was chosen',
  LINES_CHOSEN: 'The lines were chosen',
  ORIGINAL_CHOSEN: 'The payment was chosen',
  RETRIED: 'It was tried again',
  OVERPAYMENT_ACCEPTED: 'The overpayment was accepted',
  POSTED_BY_HAND: 'It was posted by hand',
  TAKEBACK_ACCEPTED: 'The takeback was accepted as a cost',
  DISMISSED: 'It was dismissed',
  CANCELLED: 'It cancelled itself with the payment it takes back',
  MOVED: 'It was booked as an entry of the provider level',
  FILE_UNPOSTED: 'The whole payment was taken out of the ledger',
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

export const ROLES: Record<ClaimPostingRole, string> = {
  DECISION: 'Answer of the payer',
  REVERSAL: 'Taken back',
  CORRECTION: 'Corrected answer',
}

export const POSTING_STATES: Record<ClaimPostingState, StateMap[string]> = {
  STAGED: { word: 'on its way', tone: 'waiting' },
  POSTED: { word: 'booked', tone: 'good' },
  NO_MONEY: { word: 'decided, nothing paid', tone: 'good' },
  PARKED: { word: 'waits for a person', tone: 'attention' },
  REVERSED: { word: 'taken back by the payer', tone: 'quiet' },
  CANCELLED: { word: 'cancelled before it was booked', tone: 'quiet' },
  UNPOSTED: { word: 'taken out of the ledger', tone: 'quiet' },
}

export const ASKED: Record<ApprovalKind, { title: string; meaning: string; effect: string }> = {
  UNPOST_CLAIM: {
    title: 'Unpost a claim',
    meaning: 'What was booked for this claim is to be turned around. The payment of the payer stays, and the claim waits to be posted right.',
    effect: 'The opposite entry is booked now, and the claim waits to be posted right.',
  },
  UNPOST_FILE: {
    title: 'Unpost a whole payment',
    meaning: 'Everything that was booked for this payment is to be turned around, because the payment should not be there.',
    effect: 'Everything that was booked for this payment is turned around now. This cannot be undone.',
  },
  POST_BY_HAND: {
    title: 'Give up more than the payer says',
    meaning: 'A person wrote by hand what counts, and it gives up more than the file of the payer does.',
    effect: 'It is booked now as it was written.',
  },
  ACCEPT_TAKEBACK: {
    title: 'Accept a takeback',
    meaning: 'The payer took money back for a claim that nobody knows. The amount becomes a cost.',
    effect: 'The amount is booked as a cost now, and nobody looks for the claim any more.',
  },
}

export const APPROVAL_STATES: Record<ApprovalState, StateMap[string]> = {
  OPEN: { word: 'waits', tone: 'waiting' },
  APPROVED: { word: 'agreed', tone: 'good' },
  REFUSED: { word: 'refused', tone: 'danger' },
  STALE: { word: 'out of date', tone: 'quiet' },
  CANCELLED: { word: 'cancelled', tone: 'quiet' },
}

export const TASKS: Record<LedgerTaskKind, { title: string; meaning: string }> = {
  WAIT_CORRECTION: { title: 'Waits for the corrected answer', meaning: 'The payer took its answer back and has not sent a new one. Ask it when the new answer comes.' },
  TAKEBACK_UNKNOWN: { title: 'Money taken without a reason', meaning: 'The payer kept money back and never said for which claim. Ask it, then name the claim at the entry of the provider level.' },
  CARRY_FORWARD_OPEN: { title: 'Carried on and not come back', meaning: 'The payer carried an amount to its next payment, and no later payment settles it.' },
  PROVIDER_LEVEL_REVIEW: { title: 'Entry with a reason to look at', meaning: 'The payer changed the payment for a reason that ClaimBuoy does not know. It is booked as another adjustment.' },
  WRITE_OFF_BACK: { title: 'A write-off came back', meaning: 'The payer took its payment back, so the amount that was written off is open again.' },
}

export const TASK_STATES: Record<LedgerTaskState, StateMap[string]> = {
  OPEN: { word: 'open', tone: 'attention' },
  DONE: { word: 'done', tone: 'good' },
}

export const ENTRY_STATES: Record<ProviderAdjustmentState, StateMap[string]> = {
  PARKED: { word: 'on its way', tone: 'waiting' },
  OPEN: { word: 'waits for its claim', tone: 'attention' },
  LINKED: { word: 'has its claim', tone: 'good' },
  REVIEW: { word: 'to look at', tone: 'attention' },
  DONE: { word: 'done', tone: 'good' },
  UNPOSTED: { word: 'taken out of the ledger', tone: 'quiet' },
}

export const ENTRY_MEANING: Record<ProviderAdjustmentState, string> = {
  PARKED: 'It is booked by itself within minutes.',
  OPEN: 'It is booked. The claim that it belongs to is found by itself when the payer takes that claim back, or you name it here.',
  LINKED: 'It is booked, and the claim that was taken back is known.',
  REVIEW: 'It is booked as another adjustment, because ClaimBuoy does not know this reason. A person should look at it.',
  DONE: 'It is booked, and nothing is left to do.',
  UNPOSTED: 'The whole payment was taken out of the ledger, and this entry with it.',
}
