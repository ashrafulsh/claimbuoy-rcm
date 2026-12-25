import type { Coverage, CoverageContent, PatientDetails, Relationship, SexCode } from '../../target/generated/billing'
import { phaseOf } from '../setup/rules'
import type { StateMap } from '../ui'

export const OLDEST_BIRTH = '1900-01-01'

export const SEXES: Record<SexCode, string> = { F: 'Female', M: 'Male', U: 'Unknown' }

export const RELATIONSHIPS: Record<Relationship, string> = {
  SELF: 'The patient',
  SPOUSE: 'The spouse of the patient',
  CHILD: 'A parent of the patient',
  OTHER: 'Somebody else',
}

export const PLACES = [
  { value: 1, label: 'First' },
  { value: 2, label: 'Second' },
  { value: 3, label: 'Third' },
]

export const placeOf = (order: number) => PLACES.find(({ value }) => value === order)?.label ?? String(order)

export const COVERAGE_STATES: StateMap = {
  now: { word: 'valid today', tone: 'good' },
  later: { word: 'starts later', tone: 'waiting' },
  past: { word: 'ended', tone: 'quiet' },
  off: { word: 'not in use', tone: 'quiet' },
}

export const coverageState = ({ content, status }: Coverage, today: string) => (status === 'INACTIVE' ? 'off' : phaseOf(content, today))

type Loose<T> = { [Key in keyof T]?: (T[Key] extends object | undefined ? Loose<NonNullable<T[Key]>> : T[Key]) | undefined }

export type DetailValues = Loose<PatientDetails>
export type CoverageValues = Loose<CoverageContent>

function given(value: unknown): unknown {
  if (typeof value === 'string') return value.trim() || undefined
  if (value === null || typeof value !== 'object') return value ?? undefined
  const kept = Object.entries(value).flatMap(([name, part]) => {
    const wanted = given(part)
    return wanted === undefined ? [] : [[name, wanted]]
  })
  return kept.length > 0 ? Object.fromEntries(kept) : undefined
}

export function detailsFrom(values: DetailValues) {
  return given({ ...values, phone: values.phone?.replace(/[\s().-]/g, '') }) as PatientDetails
}

export function coverageFrom({ subscriber, ...values }: CoverageValues) {
  return given({ ...values, subscriber: values.relationship === 'SELF' ? undefined : subscriber }) as CoverageContent
}

export function detailValues({ address, guarantor, ...details }: PatientDetails): DetailValues {
  return {
    ...details,
    phone: details.phone,
    email: details.email,
    address: { line1: address?.line1, line2: address?.line2, city: address?.city, state: address?.state, postalCode: address?.postalCode },
    guarantor: { firstName: guarantor?.firstName, lastName: guarantor?.lastName },
  }
}

export const coverageValues = (content: CoverageContent): CoverageValues => ({ ...content, lastDay: content.lastDay, subscriber: content.subscriber })
