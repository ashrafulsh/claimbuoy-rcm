import type { ChargeLine, Encounter, EncounterContent, EncounterNote, EncounterRow } from '../../target/generated/billing'
import type { Column, StateMap } from '../ui'

export const VISIT_STATES: StateMap = {
  OPEN: { word: 'open', tone: 'waiting' },
  FINALIZED: { word: 'final', tone: 'good' },
  ASKED: { word: 'final, asked to take back', tone: 'attention' },
  VOIDED: { word: 'taken back', tone: 'quiet' },
}

export const shownState = ({ state, voidAsked }: Pick<EncounterRow, 'state' | 'voidAsked'>) => (voidAsked ? 'ASKED' : state)

export const VISIT_COLUMNS: Column<EncounterRow>[] = [
  { name: 'day', title: 'Date of service', type: 'time', width: 140, value: ({ serviceDate }) => serviceDate, to: ({ id }) => `/encounters/${id}` },
  { name: 'state', title: 'State', type: 'state', width: 210, value: shownState, states: VISIT_STATES },
  { name: 'provider', title: 'Provider', type: 'text', width: 200, value: ({ providerName }) => providerName },
  { name: 'lines', title: 'Lines', type: 'number', unit: '', width: 90, value: ({ lines }) => lines },
  { name: 'charge', title: 'Charge', type: 'amount', value: ({ chargeCents }) => chargeCents },
]

export interface LineValues {
  code?: string
  modifiers?: string
  units?: number | null
  chargeCents?: number
  pointers?: string[]
  listedCents?: number | undefined
  listedFor?: string | undefined
}

export interface VisitValues {
  providerId: string
  serviceDate: string
  placeOfService: string
  diagnoses?: string[]
  lines?: LineValues[]
}

const CODE = /^[A-Z0-9][A-Z0-9.-]{0,19}$/
const MODIFIER = /^[A-Z0-9]{2}$/
const MOST = 4

export function pricedBy({ serviceDate = '', placeOfService }: Partial<VisitValues>, { code, modifiers, units }: LineValues) {
  return [serviceDate, codeOf(placeOfService), codeOf(code), words(modifiers).join(' '), String(units ?? '')].join('|')
}

const words = (text = '') => text.toUpperCase().split(/[\s,]+/).filter(Boolean)

export const codeOf = (text = '') => text.trim().toUpperCase()

export function codeFault(value: unknown) {
  return typeof value === 'string' && CODE.test(codeOf(value)) ? undefined : 'Write a code such as ZZ101.'
}

export function modifierFault(value: unknown) {
  const all = words(typeof value === 'string' ? value : '')
  return all.length <= MOST && new Set(all).size === all.length && all.every((one) => MODIFIER.test(one)) ? undefined : 'Write up to 4 different ones of 2 signs, such as 25 LT.'
}

export function pointerFault(value: unknown, diagnoses: unknown) {
  const all = Array.isArray(value) ? value : []
  const known = Array.isArray(diagnoses) ? diagnoses : []
  if (all.some((one) => !known.includes(one))) return 'This diagnosis is not on the visit any more.'
  return all.length <= MOST ? undefined : 'Pick up to 4 diagnoses.'
}

function lineOf({ code, modifiers, units, chargeCents, pointers = [] }: LineValues, diagnoses: string[]): ChargeLine {
  return {
    code: codeOf(code),
    modifiers: words(modifiers),
    units: units ?? 0,
    chargeCents: chargeCents ?? 0,
    pointers: pointers.map((one) => diagnoses.indexOf(one) + 1),
  }
}

export function contentOf({ providerId, serviceDate, placeOfService, diagnoses = [], lines = [] }: VisitValues): EncounterContent {
  return { providerId, serviceDate, placeOfService: codeOf(placeOfService), diagnoses, lines: lines.map((line) => lineOf(line, diagnoses)) }
}

export function valuesOf({ providerId, serviceDate, placeOfService, diagnoses, lines }: Encounter): VisitValues {
  return {
    providerId,
    serviceDate,
    placeOfService,
    diagnoses,
    lines: lines.map(({ code, modifiers, units, chargeCents, pointers, listedCents }) => {
      const line = { code, modifiers: modifiers.join(' '), units, chargeCents, pointers: pointers.map((place) => diagnoses[place - 1] ?? '') }
      return { ...line, ...(listedCents === undefined ? {} : { listedCents, listedFor: pricedBy({ serviceDate, placeOfService }, line) }) }
    }),
  }
}

export interface Question {
  places: number[]
  pricedBy: string[]
  uncharged: number[]
  content: EncounterContent
}

export function questionOf(values: Partial<VisitValues>): Question | undefined {
  const { serviceDate, placeOfService, providerId, diagnoses = [], lines = [] } = values
  if (!serviceDate || !providerId || !MODIFIER.test(codeOf(placeOfService))) return undefined
  const whole = lines.flatMap((line, place) => {
    const isWhole = !codeFault(line.code) && !modifierFault(line.modifiers) && !pointerFault(line.pointers, diagnoses) && typeof line.units === 'number' && line.units > 0
    return isWhole ? [{ line, place }] : []
  })
  return {
    places: whole.map(({ place }) => place),
    pricedBy: whole.map(({ line }) => pricedBy(values, line)),
    uncharged: whole.filter(({ line }) => line.chargeCents === undefined).map(({ place }) => place),
    content: contentOf({ providerId, serviceDate, placeOfService: placeOfService ?? '', diagnoses, lines: whole.map(({ line }) => line) }),
  }
}

export function noteText({ kind, code, other = '', limit = 0 }: EncounterNote): string {
  const units = `${String(limit)} ${limit === 1 ? 'unit' : 'units'}`
  switch (kind) {
    case 'CODE_NOT_VALID':
      return `${code} is not valid on this date. The visit cannot be made final.`
    case 'DIAGNOSIS_NOT_VALID':
      return `Diagnosis ${code} is not valid on this date. The visit cannot be made final.`
    case 'NOTHING_CHARGED':
      return `${code} is charged with nothing.`
    case 'TOO_MANY_UNITS':
      return `Payers usually pay at most ${units} of ${code}.`
    case 'MODIFIER_NEEDED':
      return `${code} beside ${other} needs a modifier that says why both were done.`
    case 'NOT_TOGETHER':
      return `${code} is not paid beside ${other}, with a modifier or without.`
    case 'AUTHORIZATION_MISSING':
      return `The payer wants an authorization for ${code}, and there is none.`
    case 'AUTHORIZATION_EXPIRED':
      return `The authorization for ${code} is not valid on this date.`
    case 'AUTHORIZATION_SHORT':
      return `The authorization for ${code} has only ${units} left.`
  }
}
