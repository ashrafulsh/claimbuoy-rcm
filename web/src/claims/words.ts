import type { ClaimBatchState, ClaimStatusInquiry, ClaimStatusState, ClaimRejectStage, DeadlineKind, ClaimEvent, ClaimState, ClaimSubmissionFrequency, ClaimTask, SubmissionState } from '../../target/generated/billing'
import { SentBack, type StateMap } from '../ui'

export const CLAIM_STATES: Record<ClaimState, StateMap[string]> = {
  DRAFT: { word: 'not checked yet', tone: 'quiet' },
  SCRUB_FAILED: { word: 'stopped by a rule', tone: 'danger' },
  READY: { word: 'ready to send', tone: 'attention' },
  QUEUED: { word: 'leaves now', tone: 'waiting' },
  SUBMITTED: { word: 'submitted', tone: 'waiting' },
  ACCEPTED_BY_CLEARINGHOUSE: { word: 'at the clearinghouse', tone: 'waiting' },
  ACCEPTED_BY_PAYER: { word: 'at the payer', tone: 'waiting' },
  REJECTED: { word: 'rejected', tone: 'attention', icon: SentBack },
  ADJUDICATED_PAID: { word: 'paid', tone: 'good' },
  ADJUDICATED_PARTIAL: { word: 'paid in part', tone: 'attention' },
  ADJUDICATED_DENIED: { word: 'denied', tone: 'danger' },
  CLOSED: { word: 'closed', tone: 'good' },
  VOIDED: { word: 'taken back', tone: 'quiet' },
}

export const TASKS: Record<ClaimTask, string> = {
  CORRECTION_FAILED: 'The correction did not reach the payer',
  VOID_FAILED: 'The payer was not told to take it back',
  NEW_CLAIM_FAILED: 'The new claim did not reach the payer',
  ARRIVED_LATE: 'This claim may be there twice',
  ANSWER_CONFLICT: 'The answers do not agree',
  TWO_LIVE_CLAIMS: 'The payer may pay this claim twice',
  UNKNOWN_CATEGORY: 'An answer nobody can read yet',
  NO_FILE_ANSWER: 'Nobody said whether the file was read',
  NO_CLAIM_ANSWER: 'No answer about this claim',
  NOT_FOUND_AT_PAYER: 'The payer does not know this claim',
  REMITTANCE_MISSING: 'Decided, but no remittance came',
}

export const INQUIRY_STATES: Record<ClaimStatusState, StateMap[string]> = {
  REQUESTED: { word: 'asked', tone: 'waiting' },
  QUEUED: { word: 'waits for an answer', tone: 'waiting' },
  IN_PROCESS: { word: 'at work', tone: 'good' },
  FINALIZED: { word: 'decided', tone: 'good' },
  NOT_FOUND: { word: 'not found', tone: 'danger' },
  UNCLEAR: { word: 'unclear answer', tone: 'attention' },
  FAILED: { word: 'no answer', tone: 'danger' },
}

export const ASKED_BY: Record<ClaimStatusInquiry['source'], string> = {
  PERSON: 'a person',
  WATCH: 'ClaimBuoy',
}

const INQUIRY_TROUBLES: Record<NonNullable<ClaimStatusInquiry['trouble']>, string> = {
  NO_ANSWER: 'The payer did not answer, although it was asked several times. Ask again later, or call the payer.',
  NO_PARTNER: 'No active partner takes questions for this payer. Set one up, then ask again.',
  NOT_WRITABLE: 'The record holds a sign that a question cannot carry. Correct the patient, the coverage or the provider.',
}

export function whatThePayerSays({ state, trouble, reason }: ClaimStatusInquiry) {
  if (trouble) return INQUIRY_TROUBLES[trouble]
  if (state === 'QUEUED') return 'The payer is slow. It is asked again by itself.'
  return reason
}

export const STAGES: Record<ClaimRejectStage, string> = {
  FILE: 'Left out of our file',
  ENVELOPE: 'Envelope',
  SYNTAX: 'Form of the file',
  FRONT_DOOR: 'Front door',
}

export const STAGE_MEANING: Record<ClaimRejectStage, string> = {
  FILE: 'This claim could not be written into the file and never left. Correct it, check it again and send it.',
  ENVELOPE: 'The clearinghouse sent back the whole file before it looked at a claim. There is nothing to correct on this one. Check it again and send it.',
  SYNTAX: 'The clearinghouse could not read this part of the file. It holds other claims too. Look at the code, then check it again and send it.',
  FRONT_DOOR: 'The claim was turned away before anybody judged it. Correct it, check it again and send it as a first claim.',
}

export const REJECTED_OR_DENIED = 'A rejected claim was never judged: correct it and send it again before the filing limit. A denied claim was judged and not paid, and needs a correction or an appeal.'

export const SUBMISSION_STATES: Record<SubmissionState, StateMap[string]> = {
  QUEUED: { word: 'leaves now', tone: 'waiting' },
  SUBMITTED: { word: 'sent', tone: 'good' },
  OMITTED: { word: 'left out of the file', tone: 'danger' },
  ABANDONED: { word: 'never sent', tone: 'quiet' },
  ACCEPTED: { word: 'at the clearinghouse', tone: 'good' },
  ACCEPTED_BY_PAYER: { word: 'at the payer', tone: 'good' },
  REJECTED: { word: 'rejected', tone: 'attention', icon: SentBack },
}

export const FREQUENCIES: Record<ClaimSubmissionFrequency, string> = {
  '1': 'First claim',
  '7': 'Correction',
  '8': 'Take back',
}

export const LIMITS: Record<DeadlineKind, string> = {
  FILING_ORIGINAL: 'First claim',
  FILING_CORRECTED: 'Correction',
}

export const BATCH_STATES: Record<ClaimBatchState, StateMap[string]> = {
  QUEUED: { word: 'on its way', tone: 'waiting' },
  UNKNOWN: { word: 'asking the clearinghouse', tone: 'attention' },
  HELD: { word: 'held', tone: 'danger' },
  REFUSED: { word: 'refused', tone: 'danger' },
  SENT: { word: 'sent', tone: 'good' },
  ABANDONED: { word: 'not sent', tone: 'quiet' },
}

export const BATCH_MEANING: Record<ClaimBatchState, string> = {
  QUEUED: 'The claims are written into a file and handed to the clearinghouse. This page follows by itself.',
  UNKNOWN: 'The file left, and the clearinghouse did not confirm it. It is asked whether it has the file before anything is sent again.',
  HELD: 'The file does not get through, and nobody tries again by themselves. Its claims stay here until you decide.',
  REFUSED: 'The clearinghouse did not take the file. Its claims stay here until you decide.',
  SENT: 'The clearinghouse has the file.',
  ABANDONED: 'This batch did not go out and never will. Its claims can be sent again.',
}

const HTTP = /^HTTP_(\d{3})$/
const SIGNED_WRONGLY = ['401', '403']

export function whyHeld(code: string) {
  if (code === 'NO_PARTNER') return 'No active partner takes the claims of this payer. Set one up, then send again.'
  if (code === 'CONTROL_NUMBER_REUSED') return 'The clearinghouse has another file under this number. Mark the batch as not sent. Its claims then leave under a new number.'
  if (code === 'ALL_LEFT_OUT') return 'No claim of this batch could be written into the file. Each one says why.'
  const [, status] = HTTP.exec(code) ?? []
  if (!status) return `The clearinghouse said ${code}.`
  return SIGNED_WRONGLY.includes(status)
    ? `The clearinghouse does not accept our signature (${status}). Correct the key on the page of the partner, then send again.`
    : `The clearinghouse answered with ${status}.`
}

const HAPPENED: Record<string, string> = {
  BUILT: 'Made from the visit',
  LEFT_OUT: 'Left out of the file',
  NOT_SENT: 'Not sent, given back',
  VISIT_TAKEN_BACK: 'The visit was taken back',
  TASK_CLOSED: 'Seen by a person',
  ARRIVED_LATE: 'The file that counted as not sent arrived',
  ANSWER_ACCEPTED: 'Answer: accepted',
  ANSWER_REJECTED: 'Answer: rejected',
  ANSWER_NOTED: 'Answer that changes nothing',
  PAYER_HAS_IT: 'The payer answered an earlier try',
  DECIDED: 'The payer decided',
  NOTHING_OPEN: 'Nothing is open with the payer',
  UNPOSTED: 'The posting was taken back',
  STATUS_REPORTED: 'The payer said where the claim is',
  NO_FILE_ANSWER: 'No answer about the file in time',
  NO_CLAIM_ANSWER: 'No answer about the claim in time',
  REMITTANCE_MISSING: 'No remittance in time',
}

export function happened({ kind, to }: ClaimEvent) {
  const known = HAPPENED[kind]
  if (known) return known
  const word = to ? CLAIM_STATES[to].word : kind
  return word.charAt(0).toUpperCase() + word.slice(1)
}
