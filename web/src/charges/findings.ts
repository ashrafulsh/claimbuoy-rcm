import type { EncounterState, ScrubFinding, ScrubTarget } from '../../target/generated/billing'

interface Place {
  target: ScrubTarget
  lineNo?: number
  encounterId: string
  patientId: string
  state: EncounterState
}

const PATIENT_WORDS = { PATIENT: 'Open patient', COVERAGE: 'Open coverage of the patient', ELIGIBILITY: 'Check the insurance' }

function fieldOf(target: ScrubTarget, lineNo?: number) {
  if (target === 'VISIT') return 'serviceDate'
  if (target === 'DIAGNOSES') return 'diagnoses'
  return lineNo === undefined ? undefined : `lines_${String(lineNo - 1)}_code`
}

export function repairOf({ target, lineNo, encounterId, patientId, state }: Place, may: (permission: string) => boolean) {
  switch (target) {
    case 'AUTHORIZATION':
      return may('priorauth.write') ? { label: 'Request authorization', to: `/patients/${patientId}/prior-auths/new` } : { label: 'Open patient', to: `/patients/${patientId}` }
    case 'PATIENT':
    case 'COVERAGE':
    case 'ELIGIBILITY':
      return { label: PATIENT_WORDS[target], to: `/patients/${patientId}` }
    case 'VISIT':
    case 'DIAGNOSES':
    case 'LINE': {
      const field = state === 'OPEN' && may('encounter.write') ? fieldOf(target, lineNo) : undefined
      return field ? { label: 'Go to the field', to: `/encounters/${encounterId}#${field}` } : undefined
    }
  }
}

const weightOf = ({ severity, overridden }: ScrubFinding) => (overridden ? 2 : severity === 'ERROR' ? 0 : 1)

export const inOrder = (findings: ScrubFinding[]) => findings.toSorted((one, other) => weightOf(one) - weightOf(other))

export function verdictOf(findings: ScrubFinding[]) {
  const errors = findings.filter((one) => weightOf(one) === 0).length
  if (errors > 0) return `${String(errors)} ${errors === 1 ? 'finding stops' : 'findings stop'} this claim.`
  return findings.some((one) => weightOf(one) === 1) ? 'Nothing stops this claim, but look at the warnings.' : 'Nothing stops this claim.'
}
