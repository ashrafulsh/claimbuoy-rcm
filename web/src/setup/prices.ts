import type { Contract, ContractContent, ContractStatus, ContractTerm, NoPriceReason, PriceMethod, PriceStep } from '../../target/generated/billing'
import type { StateMap } from '../ui'

export const CONTRACT_STATES: Record<ContractStatus, StateMap[string]> = {
  DRAFT: { word: 'draft, not in use', tone: 'waiting' },
  ACTIVE: { word: 'in use', tone: 'good' },
  ENDED: { word: 'replaced', tone: 'quiet' },
}

export const METHODS: Record<PriceMethod, string> = {
  FEE_SCHEDULE: 'Percent of a fee schedule',
  PERCENT_OF_CHARGE: 'Percent of the charge',
  FLAT: 'Fixed amount for each unit',
}

export const NO_PRICE: Record<NoPriceReason, string> = {
  NO_CONTRACT: 'No price: no contract is valid on this day.',
  NO_TERM: 'No price: no term of the contract covers this code.',
  NO_FEE: 'No price: the fee schedule has no fee for this code on this day.',
}

export interface ContractValues extends Omit<ContractContent, 'reductions'> {
  reductions: string
}

export const valuesOf = ({ head: { name, firstDay, lastDay }, reductions, terms }: Contract): ContractValues => ({
  name,
  firstDay,
  ...(lastDay ? { lastDay } : {}),
  reductions: reductions.join(', '),
  terms,
})

const asTerm = ({ multipleProcedureGroup, ...term }: ContractTerm): ContractTerm => ({
  ...term,
  lesserOfCharge: Boolean(term.lesserOfCharge),
  ...(multipleProcedureGroup ? { multipleProcedureGroup } : {}),
})

export const contentOf = ({ name, firstDay, lastDay, reductions, terms }: ContractValues): ContractContent => ({
  name,
  firstDay,
  ...(lastDay ? { lastDay } : {}),
  reductions: reductions.split(/[\s,]+/).filter(Boolean),
  terms: terms.map(asTerm),
})

const money = (cents: number) => (cents / 100).toFixed(2)

export function priceOf({ method, percent = '', feeScheduleId = '', flatCents = 0 }: ContractTerm, names: Contract['feeScheduleNames']) {
  if (method === 'FLAT') return `${money(flatCents)} for each unit`
  return method === 'PERCENT_OF_CHARGE' ? `${percent}% of the charge` : `${percent}% of ${names[feeScheduleId] ?? 'a fee schedule'}`
}

export function reductionsOf(reductions: string[]) {
  const [first = '100', ...later] = reductions
  if (later.length === 0) return `${first}% for every procedure`
  return `${first}% for the first, ${later.map((percent) => `${percent}%`).join(', then ')} for the ones after it`
}

const TERM_WORDS: Record<PriceMethod, (value: string) => string> = {
  FEE_SCHEDULE: (percent) => `${percent}% of the fee schedule`,
  PERCENT_OF_CHARGE: (percent) => `${percent}% of the charge`,
  FLAT: (amount) => `${amount} for each unit`,
}

export function stepWords({ kind, inputs }: PriceStep): string {
  const [one = '', two = '', three = ''] = inputs
  switch (kind) {
    case 'CONTRACT':
      return `Contract ${one}, version ${two}`
    case 'TERM':
      return `Term ${one}: ${TERM_WORDS[two as PriceMethod](three)}`
    case 'FEE':
      return [`Fee of ${one}`, two && `with modifier ${two}`, three && `at place ${three}`].filter(Boolean).join(' ')
    case 'BASE':
      return inputs.join(' × ')
    case 'REDUCTION':
      return `Number ${three} by amount in its group: ${one} × ${two}`
    case 'ROUNDED':
      return 'Rounded once, to the cent'
    case 'CHARGE':
      return `Not more than the charge of ${one}`
  }
}
