import type { FieldFault, KeptRule, Problem, Rule, RuleTest, ScrubSeverity, ScrubTarget } from '../../target/generated/billing'
import { RequestFailed } from '../api/request'
import type { StateMap } from '../ui'
import { readText, textOf } from './conditions'

export const RULE_SET_STATES: StateMap = {
  DRAFT: { word: 'draft', tone: 'waiting' },
  PUBLISHED: { word: 'published', tone: 'good' },
  RETIRED: { word: 'replaced', tone: 'quiet' },
}

export const SEVERITY_WORDS: Record<ScrubSeverity, string> = { ERROR: 'Stops the claim', WARNING: 'Warns only' }
export const SEVERITY_STATES: StateMap = {
  ERROR: { word: 'stops', tone: 'danger' },
  WARNING: { word: 'warns', tone: 'attention' },
}

export const TARGET_WORDS: Record<ScrubTarget, string> = {
  PATIENT: 'The patient',
  COVERAGE: 'The coverage',
  ELIGIBILITY: 'The insurance check',
  AUTHORIZATION: 'The prior authorization',
  VISIT: 'The visit',
  DIAGNOSES: 'The diagnoses',
  LINE: 'The line',
}

export type RuleValues = Omit<Rule, 'condition'> & { condition: string }

export function ruleOf({ condition, ...rest }: RuleValues): Rule {
  const read = readText(condition)
  if ('fault' in read) throw new Error(read.fault)
  return { ...rest, code: rest.code.trim().toUpperCase(), condition: read.condition }
}

export const ruleValuesOf = ({ condition, ...rest }: Rule): RuleValues => ({ ...rest, condition: textOf(condition) })

export const NEW_RULE: Partial<RuleValues> = {
  severity: 'ERROR',
  payers: [],
  practices: [],
  target: 'LINE',
  condition: textOf({ forEach: 'lines', where: { eq: ['line.code', ''] } }),
}

const PARTS: [keyof Rule, string][] = [
  ['name', 'Name'],
  ['severity', 'Weight'],
  ['payers', 'Payers'],
  ['practices', 'Clients'],
  ['condition', 'Condition'],
  ['message', 'Finding'],
  ['fix', 'How to repair it'],
  ['target', 'Where it is repaired'],
]

export interface ChangedPart {
  name: string
  before?: string
  after?: string
}

export interface Difference {
  code: string
  kind: 'ADDED' | 'REMOVED' | 'CHANGED'
  parts: ChangedPart[]
}

export const DIFFERENCES: StateMap = {
  ADDED: { word: 'new', tone: 'good' },
  REMOVED: { word: 'gone', tone: 'danger' },
  CHANGED: { word: 'changed', tone: 'attention' },
}

function partText(rule: Rule | undefined, part: keyof Rule): string | undefined {
  if (!rule) return undefined
  const value = rule[part]
  if (part === 'condition') return textOf(value)
  if (Array.isArray(value)) return value.toSorted().join(', ') || 'All'
  if (part === 'severity') return SEVERITY_WORDS[rule.severity]
  return part === 'target' ? TARGET_WORDS[rule.target] : String(value ?? 'All')
}

function changedParts(before: Rule | undefined, after: Rule | undefined): ChangedPart[] {
  return PARTS.flatMap(([part, name]) => {
    const [old, next] = [partText(before, part), partText(after, part)]
    return old === next ? [] : [{ name, ...(old === undefined ? {} : { before: old }), ...(next === undefined ? {} : { after: next }) }]
  })
}

export function differencesOf(before: KeptRule[], after: KeptRule[]): Difference[] {
  const old = new Map(before.map(({ rule }) => [rule.code, rule]))
  const next = new Map(after.map(({ rule }) => [rule.code, rule]))
  return [...new Set([...old.keys(), ...next.keys()])].toSorted().flatMap((code) => {
    const [was, is] = [old.get(code), next.get(code)]
    const parts = changedParts(was, is)
    return parts.length === 0 ? [] : [{ code, kind: was ? (is ? 'CHANGED' : 'REMOVED') : 'ADDED', parts }]
  })
}

const OFTEN = 0.25

export function oftenOf({ visits, results }: RuleTest) {
  return results.filter(({ total }) => total > visits * OFTEN)
}

export const shareOf = (count: number, visits: number) => (visits === 0 ? '0 %' : `${String(Math.round((count / visits) * 100))} %`)

const CONDITION = '#/condition'

function placed({ pointer, detail }: FieldFault): FieldFault {
  const inner = pointer.startsWith(`${CONDITION}/`) ? pointer.slice(CONDITION.length + 1) : ''
  return inner ? { pointer: CONDITION, detail: `At ${inner}: ${detail}` } : { pointer, detail }
}

export async function withPlaces<T>(saving: Promise<T>): Promise<T> {
  try {
    return await saving
  } catch (failure) {
    if (failure instanceof RequestFailed && failure.faults) {
      throw new RequestFailed(failure.message, failure.traceId, failure.status, { type: failure.type ?? '', errors: failure.faults.map(placed) } as Problem)
    }
    throw failure
  }
}
