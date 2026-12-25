import type { AdjustmentGroup, AdjustmentMeaning, CodeKind, PayerKind } from '../../target/generated/billing'
import type { StateMap } from '../ui'

export const ACTIVE_STATES: StateMap = {
  ACTIVE: { word: 'in use', tone: 'good' },
  INACTIVE: { word: 'not in use', tone: 'quiet' },
}

export const PAYER_KINDS: Record<PayerKind, string> = { COMMERCIAL: 'Commercial', GOVERNMENT: 'Government' }

export const CODE_KINDS: Record<CodeKind, string> = {
  PROCEDURE: 'Procedures',
  MODIFIER: 'Modifiers',
  DIAGNOSIS: 'Diagnoses',
  ADJUSTMENT_REASON: 'Adjustment reasons',
  REMARK: 'Remarks',
  CLAIM_STATUS_CATEGORY: 'Claim status categories',
  CLAIM_STATUS: 'Claim statuses',
  SERVICE_TYPE: 'Service types',
  PLACE_OF_SERVICE: 'Places of service',
  AUTH_REASON: 'Authorization reasons',
  PAIR_EDIT: 'Pairs not billed together',
  UNIT_EDIT: 'Most units of a code',
}

export const GROUPS: Record<AdjustmentGroup, string> = {
  PROVIDER: 'CO, the practice carries it',
  PATIENT: 'PR, the patient owes it',
  OTHER_PAYER: 'OA, another payer or reason',
}

export const MEANINGS: Record<AdjustmentMeaning, string> = {
  CONTRACTUAL: 'Agreed discount',
  PATIENT_DEDUCTIBLE: 'Deductible of the patient',
  PATIENT_COINSURANCE: 'Coinsurance of the patient',
  PATIENT_COPAY: 'Copay of the patient',
  PATIENT_NONCOVERED: 'Not covered, the patient pays',
  DENIAL: 'Denial, needs work',
  PRIOR_PAYER: 'Paid by an earlier payer',
  SEQUESTRATION: 'Sequestration',
}

export function choices<Value extends string>(words: Record<Value, string>) {
  return (Object.entries(words) as [Value, string][]).map(([value, label]) => ({ value, label }))
}
