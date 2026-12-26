import type { AnswerEntryKind, Direction, FileReason, FileState } from '../../target/generated/edi'
import type { StateMap } from '../ui'

export const WAYS: Record<Direction, string> = { IN: 'From the partner', OUT: 'To the partner' }

export const FILE_STATES: Record<FileState, StateMap[string]> = {
  RECEIVED: { word: 'waits to be read', tone: 'waiting' },
  PROCESSING: { word: 'is being read', tone: 'waiting' },
  PROCESSED: { word: 'read', tone: 'good' },
  PROCESSED_WITH_ISSUES: { word: 'read, with faults', tone: 'attention' },
  QUARANTINED: { word: 'held back', tone: 'danger' },
  DUPLICATE_FILE: { word: 'came twice', tone: 'quiet' },
  PREPARED: { word: 'waits to be sent', tone: 'waiting' },
  SENT: { word: 'sent', tone: 'good' },
  UNKNOWN: { word: 'sent, not confirmed', tone: 'attention' },
}

export const REASONS: Record<FileReason, string> = {
  CONTROL_NUMBER_REUSED: 'Number used before',
  UNREADABLE: 'Cannot be read',
  WRONG_PARTNER: 'Not from this partner',
  TOO_LARGE: 'Larger than 50 MB',
  TOO_MANY_PARTS: 'Too many parts',
  PROCESSING_FAILED: 'Reading failed',
  REFUSED_BY_PARTNER: 'Refused by the partner',
  WITHDRAWN: 'Taken back',
}

export const ADVICE: Record<FileReason, string> = {
  CONTROL_NUMBER_REUSED: 'Another file with this control number and day was read already. Ask the partner whether both are real before you release this one.',
  UNREADABLE: 'The file is cut off or its envelope is broken. Ask the partner to send it again. A release reads what can be read.',
  WRONG_PARTNER: 'The sender or the receiver in the envelope is not the one of this partner. Compare the ids with the page of the partner.',
  TOO_LARGE: 'Nothing of it was kept, and the partner still offers it. Ask the partner to split it.',
  TOO_MANY_PARTS: 'One file may hold 20 envelopes and 20,000 transactions. Nothing of this one was read. Ask the partner to split it.',
  PROCESSING_FAILED: 'The reading stopped more than once. Release the file to try again, and tell the platform operator if it comes back.',
  REFUSED_BY_PARTNER: 'The partner did not take this file, or kept another one under its number. It is not sent again by itself.',
  WITHDRAWN: 'The batch was marked as not sent. Its claims leave in a new file.',
}

export const SET_STATES: StateMap = {
  ACCEPTED: { word: 'accepted', tone: 'good' },
  REJECTED: { word: 'rejected', tone: 'danger' },
  WRITTEN: { word: 'written by us', tone: 'quiet' },
}

export const ANSWERS: Record<AnswerEntryKind, string> = {
  TA1: 'Answer to an envelope (TA1)',
  '999': 'Answer to the syntax (999)',
  '277CA': 'Answer to claims (277CA)',
}

export const PARTNER_STATES: StateMap = {
  ACTIVE: { word: 'in use', tone: 'good' },
  INACTIVE: { word: 'paused', tone: 'quiet' },
}

const KILOBYTE = 1024

export function sizeOf(bytes: number) {
  if (bytes < KILOBYTE) return `${String(bytes)} bytes`
  const kilobytes = bytes / KILOBYTE
  return kilobytes < KILOBYTE ? `${kilobytes.toFixed(1)} KB` : `${(kilobytes / KILOBYTE).toFixed(1)} MB`
}
