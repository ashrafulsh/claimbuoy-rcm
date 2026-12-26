import type { RuleCondition, RuleField } from '../../target/generated/billing'

export const LOOKS_AT = {
  claim: 'the whole claim',
  'forEach lines': 'each line, one finding for every line',
  'forAny lines': 'the lines, one finding for the first',
  'forEach diagnoses': 'each diagnosis, one finding for every one',
  'forAny diagnoses': 'the diagnoses, one finding for the first',
}
export type LooksAt = keyof typeof LOOKS_AT

export const PREPARED = {
  pairConflict: 'Is part of another line of the day',
  unitsOver: 'Has more units than are paid',
  authNeeded: 'Needs an authorization, there or not',
  duplicateOfEncounter: 'Is charged on another visit',
}

export const OPERATORS = {
  eq: 'is',
  notEq: 'is not, or is missing',
  ne: 'is another than',
  in: 'is one of',
  notIn: 'is none of',
  gt: 'is more than',
  gte: 'is at least',
  lt: 'is less than',
  lte: 'is at most',
  matches: 'looks like',
  exists: 'is there',
  missing: 'is missing',
}
export type Operator = keyof typeof OPERATORS

const ORDERS: Operator[] = ['gt', 'gte', 'lt', 'lte']
const WITHOUT_VALUE: Operator[] = ['exists', 'missing']
const WITH_LIST: Operator[] = ['in', 'notIn']

export const hasValue = (operator: Operator) => !WITHOUT_VALUE.includes(operator)
export const hasList = (operator: Operator) => WITH_LIST.includes(operator)

export function operatorsOf(field: RuleField | undefined) {
  const type = field?.type ?? 'TEXT'
  const isText = type === 'TEXT' || type === 'TEXTS'
  return (Object.keys(OPERATORS) as Operator[]).filter((one) => {
    if (one === 'matches') return isText
    return ORDERS.includes(one) ? !isText && type !== 'FLAG' : !(hasList(one) && type === 'FLAG')
  })
}

export interface Check {
  field: string
  operator: Operator
  value?: unknown
}

export interface Simple {
  looksAt: LooksAt
  join: 'all' | 'any'
  checks: Check[]
}

const isPart = (value: unknown): value is RuleCondition => typeof value === 'object' && value !== null && !Array.isArray(value)
const onlyKey = (part: RuleCondition) => (Object.keys(part).length === 1 ? Object.keys(part)[0] : undefined)

function checkOf(part: unknown): Check | undefined {
  if (!isPart(part)) return undefined
  const key = onlyKey(part)
  const content = key === undefined ? undefined : part[key]
  if (key === undefined) return undefined
  if (key in PREPARED) return content === 'line' ? { field: key, operator: 'eq' } : undefined
  if (key === 'not') {
    const inner = isPart(content) && onlyKey(content) === 'eq' ? checkOf(content) : undefined
    return inner ? { ...inner, operator: 'notEq' } : undefined
  }
  if (!(key in OPERATORS) || key === 'notEq') return undefined
  const operator = key as Operator
  if (!hasValue(operator)) return typeof content === 'string' ? { field: content, operator } : undefined
  if (!Array.isArray(content) || content.length !== 2 || typeof content[0] !== 'string') return undefined
  const value: unknown = content[1]
  return Array.isArray(value) === hasList(operator) ? { field: content[0], operator, value } : undefined
}

export function simpleOf(condition: unknown): Simple | undefined {
  if (!isPart(condition)) return undefined
  const loop = 'where' in condition ? (['forEach', 'forAny'] as const).find((one) => one in condition) : undefined
  const looksAt = loop ? `${loop} ${String(condition[loop])}` : 'claim'
  if (!(looksAt in LOOKS_AT) || (loop && Object.keys(condition).length !== 2)) return undefined
  const inner = loop ? condition.where : condition
  if (!isPart(inner)) return undefined
  const join = onlyKey(inner) === 'any' ? 'any' : 'all'
  const parts = join in inner ? inner[join] : [inner]
  if (!Array.isArray(parts)) return undefined
  const checks = parts.map(checkOf).filter((one) => one !== undefined)
  return checks.length === parts.length ? { looksAt: looksAt as LooksAt, join, checks } : undefined
}

function partOf({ field, operator, value }: Check): RuleCondition {
  if (field in PREPARED) return { [field]: 'line' }
  if (!hasValue(operator)) return { [operator]: field }
  return operator === 'notEq' ? { not: { eq: [field, value] } } : { [operator]: [field, value] }
}

export function conditionOf({ looksAt, join, checks }: Simple): RuleCondition {
  const parts = checks.map(partOf)
  const [first] = parts
  const inner = join === 'all' && first && parts.length === 1 ? first : { [join]: parts }
  const [loop, list] = looksAt.split(' ')
  return loop && list ? { [loop]: list, where: inner } : inner
}

const loopFirst = (one: string, other: string) => Number(one === 'where') - Number(other === 'where')

function tidy(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(tidy)
  if (!isPart(value)) return value
  return Object.fromEntries(
    Object.keys(value)
      .toSorted(loopFirst)
      .map((key) => [key, tidy(value[key])]),
  )
}

export const textOf = (condition: unknown) => JSON.stringify(tidy(condition), null, 2)

export function readText(text: string): { condition: RuleCondition } | { fault: string } {
  try {
    const condition: unknown = JSON.parse(text)
    return isPart(condition) ? { condition } : { fault: 'Write a condition between { and }.' }
  } catch {
    return { fault: 'This is not valid JSON.' }
  }
}

export function blankFor(field: RuleField | undefined, operator: Operator): unknown {
  if (hasList(operator)) return []
  if (field?.type === 'FLAG') return true
  return field && ['NUMBER', 'NUMBERS', 'MONEY'].includes(field.type) ? 0 : ''
}
