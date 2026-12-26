import type { ClaimReject, ClaimRow, ScrubTarget } from '../../target/generated/billing'
import { repairOf } from '../charges/findings'

const ABOUT: Record<string, ScrubTarget> = { IL: 'COVERAGE', QC: 'PATIENT' }
const FIELDS: Record<string, ScrubTarget> = { patient: 'PATIENT', coverage: 'COVERAGE', subscriber: 'COVERAGE', priorAuthorization: 'AUTHORIZATION' }

function targetOf({ stage, codes }: ClaimReject): ScrubTarget {
  const [first = ''] = codes
  if (stage === 'FILE') return FIELDS[/^\w*/.exec(first)?.[0] ?? ''] ?? 'VISIT'
  return ABOUT[first.split(':')[2] ?? ''] ?? 'VISIT'
}

export function fixOf({ reject, encounterId, patientId }: Pick<ClaimRow, 'reject' | 'encounterId' | 'patientId'>, may: (permission: string) => boolean) {
  if (!reject || reject.stage === 'ENVELOPE' || reject.stage === 'SYNTAX') return undefined
  return repairOf({ target: targetOf(reject), encounterId, patientId, state: 'FINALIZED' }, may) ?? { label: 'Open visit', to: `/encounters/${encounterId}` }
}
