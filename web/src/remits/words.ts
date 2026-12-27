import type { RemittanceIssueCode, RemittanceState } from '../../target/generated/edi'
import type { StateMap } from '../ui'

export const REMIT_STATES: Record<RemittanceState, StateMap[string]> = {
  READING: { word: 'is being read', tone: 'waiting' },
  CHECKED: { word: 'adds up, on its way', tone: 'waiting' },
  HELD: { word: 'held', tone: 'danger' },
  DUPLICATE_SUSPECT: { word: 'may be a duplicate', tone: 'attention' },
  RELEASED: { word: 'released', tone: 'good' },
  DISCARDED: { word: 'put aside', tone: 'quiet' },
}

export const MEANING: Record<RemittanceState, string> = {
  READING: 'The claims are being read and checked. This page follows.',
  CHECKED: 'All figures agree. The claims go to the ledger now.',
  HELD: 'Nothing of it went to the ledger.',
  DUPLICATE_SUSPECT: 'An earlier payment has the same payer, payee and number. Nothing of this one went to the ledger.',
  RELEASED: 'Every claim went to the ledger once.',
  DISCARDED: 'A person put it aside. Nothing of it went to the ledger.',
}

export const ISSUES: Record<RemittanceIssueCode, string> = {
  LINE_UNBALANCED: 'Line does not add up',
  CLAIM_UNBALANCED: 'Claim does not add up',
  CHARGE_DIFFERS: 'Lines charge another sum than the claim',
  TOO_MANY_LINES: 'Too many lines',
  TOO_MANY_ADJUSTMENTS: 'Too many adjustments',
  REVERSAL_PR_OMITTED: 'Taken back without the part of the patient',
  TOTAL_UNBALANCED: 'Payment does not add up',
  NEGATIVE_PAYMENT: 'Payment below zero',
  TOO_MANY_PROVIDER_ENTRIES: 'Too many provider level entries',
  PAYEE_UNKNOWN: 'Payee not known',
  PAYER_UNKNOWN: 'Payer not known',
}

export const ADVICE: Partial<Record<RemittanceIssueCode, string>> = {
  TOTAL_UNBALANCED: 'Nobody can say which claim is wrong, so it cannot be released. Ask the payer for a corrected file and put this one aside.',
  NEGATIVE_PAYMENT: 'A payer cannot pay less than nothing. Ask the payer for a corrected file and put this one aside.',
  TOO_MANY_PROVIDER_ENTRIES: 'At most 2,000 are read. Ask the payer to split the payment and put this one aside.',
  PAYEE_UNKNOWN: 'No practice of this company has the number of the payee. A person who may change partners can say whose payment it is.',
  PAYER_UNKNOWN: 'The payer is not among those behind this partner. A person who may change partners can say who paid.',
}

export const PROVIDER_REASONS: Record<string, string> = {
  WO: 'WO, takes back what was paid too much',
  FB: 'FB, balance carried forward',
  L6: 'L6, interest',
  '72': '72, refund of the practice arrived',
}
