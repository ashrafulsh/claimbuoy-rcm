import { useId } from 'react'
import { useListRuleFields, type RuleField, type RuleFields } from '../../target/generated/billing'
import { Button, DayInput, Input, InputNumber, MoneyInput, MultiSelect, Select } from '../ui'
import { blankFor, conditionOf, hasList, hasValue, LOOKS_AT, OPERATORS, operatorsOf, PREPARED, readText, simpleOf, textOf, type Check, type LooksAt, type Operator, type Simple } from './conditions'
import { choices } from './words'

const JOINS = [
  { value: 'all', label: 'every check is true' },
  { value: 'any', label: 'one of the checks is true' },
]
const YES_NO = [
  { value: true, label: 'yes' },
  { value: false, label: 'no' },
]
const LIST_OF = { claim: 'CLAIM', lines: 'LINES', diagnoses: 'DIAGNOSES' }

const MONEY = /^-?\d+(\.\d{1,2})?$/

const typedOf = (field: RuleField, value: unknown) => (field.type === 'MONEY' && typeof value === 'number' ? (value / 100).toFixed(2) : String(value))

function wantedOf(field: RuleField, typed: string): string | number {
  if (field.type === 'MONEY' && MONEY.test(typed)) return Math.round(Number(typed) * 100)
  return isNumber(field) && /^-?\d+$/.test(typed) ? Number(typed) : typed
}

const isNumber = (field: RuleField) => field.type === 'NUMBER' || field.type === 'NUMBERS'

function Value({ label, check, field, onChange }: { label: string; check: Check; field: RuleField; onChange: (value: unknown) => void }) {
  const { operator, value } = check
  if (hasList(operator)) {
    const values = Array.isArray(value) ? value.map((one) => typedOf(field, one)) : []
    return (
      <MultiSelect
        aria-label={label}
        mode={field.choices.length > 0 ? 'multiple' : 'tags'}
        tokenSeparators={[',', ' ']}
        value={values}
        options={field.choices.map((one) => ({ value: one, label: one }))}
        notFoundContent={field.type === 'MONEY' ? 'Type an amount in dollars and press Enter' : 'Type a value and press Enter'}
        onChange={(all: string[]) => {
          onChange(all.map((one) => wantedOf(field, one)))
        }}
      />
    )
  }
  if (field.type === 'FLAG') return <Select aria-label={label} value={value === true} options={YES_NO} onChange={onChange} />
  if (field.choices.length > 0 && operator !== 'matches') {
    return <Select aria-label={label} value={value === '' ? null : value} placeholder="Pick one" options={field.choices.map((one) => ({ value: one, label: one }))} onChange={onChange} />
  }
  if (isNumber(field)) return <InputNumber aria-label={label} precision={0} value={typeof value === 'number' ? value : null} onChange={(typed) => { onChange(typed ?? '') }} />
  if (field.type === 'MONEY') return <MoneyInput label={label} {...(typeof value === 'number' ? { value } : {})} onChange={(cents) => { onChange(cents ?? '') }} />
  const text = typeof value === 'string' ? value : ''
  if (field.type === 'DATE') return <DayInput aria-label={label} value={text} onChange={(day) => { onChange(day ?? '') }} />
  return <Input aria-label={label} autoComplete="off" spellCheck={false} maxLength={60} value={text} placeholder={operator === 'matches' ? 'ZZ3*' : ''} onChange={({ target }) => { onChange(target.value) }} />
}

interface CheckRowProps {
  place: number
  check: Check
  fields: RuleField[]
  hasPrepared: boolean
  onChange: (check: Check) => void
  onRemove: (() => void) | undefined
}

function CheckRow({ place, check, fields, hasPrepared, onChange, onRemove }: CheckRowProps) {
  const field = fields.find(({ name }) => name === check.field)
  const isPrepared = check.field in PREPARED
  const options = [
    { label: 'Fields', options: fields.map(({ name }) => ({ value: name, label: name })) },
    ...(hasPrepared ? [{ label: 'Ready checks of a line', options: choices(PREPARED) }] : []),
  ]
  return (
    <div role="group" aria-label={`Check ${String(place)}`} className="cb-check">
      <Select
        aria-label="What"
        showSearch
        optionFilterProp="label"
        placeholder="Pick a field"
        value={check.field || null}
        options={options}
        onChange={(name: string) => {
          const next = fields.find((one) => one.name === name)
          const operator = operatorsOf(next).includes(check.operator) ? check.operator : 'eq'
          onChange({ field: name, operator, value: blankFor(next, operator) })
        }}
      />
      {isPrepared ? <span /> : (
        <Select
          aria-label="How"
          value={check.operator}
          options={operatorsOf(field).map((value) => ({ value, label: OPERATORS[value] }))}
          onChange={(operator: Operator) => {
            const keeps = hasList(operator) === hasList(check.operator) && check.value !== undefined
            onChange({ ...check, operator, value: keeps ? check.value : blankFor(field, operator) })
          }}
        />
      )}
      {field && hasValue(check.operator) ? <Value label="Value" check={check} field={field} onChange={(value) => { onChange({ ...check, value }) }} /> : <span />}
      {onRemove ? <Button onClick={onRemove}>Remove</Button> : <span />}
    </div>
  )
}

function Guided({ simple, fields, onChange }: { simple: Simple; fields: RuleField[]; onChange: (simple: Simple) => void }) {
  const { looksAt, join, checks } = simple
  const list = looksAt === 'claim' ? 'claim' : (looksAt.split(' ')[1] as 'lines' | 'diagnoses')
  const usable = fields.filter((one) => one.list === 'CLAIM' || one.list === LIST_OF[list])
  const ids = useId()
  return (
    <div className="cb-checks">
      <div className="cb-field">
        <label htmlFor={`${ids}-looks`}>Looks at</label>
        <Select
          id={`${ids}-looks`}
          value={looksAt}
          options={choices(LOOKS_AT)}
          onChange={(next: LooksAt) => {
            onChange({ ...simple, looksAt: next })
          }}
        />
      </div>
      <div className="cb-field">
        <label htmlFor={`${ids}-join`}>Finds something when</label>
        <Select
          id={`${ids}-join`}
          value={join}
          options={JOINS}
          onChange={(next: string) => {
            onChange({ ...simple, join: next === 'any' ? 'any' : 'all' })
          }}
        />
      </div>
      {checks.map((check, at) => (
        <CheckRow
          key={at}
          place={at + 1}
          check={check}
          fields={usable}
          hasPrepared={list === 'lines'}
          onChange={(next) => {
            onChange({ ...simple, checks: checks.with(at, next) })
          }}
          onRemove={
            checks.length > 1
              ? () => {
                  onChange({ ...simple, checks: checks.toSpliced(at, 1) })
                }
              : undefined
          }
        />
      ))}
      <div>
        <Button
          onClick={() => {
            onChange({ ...simple, checks: [...checks, { field: '', operator: 'eq', value: '' }] })
          }}
        >
          Add check
        </Button>
      </div>
    </div>
  )
}

export function ConditionInput({ id, value = '', onChange }: { id?: string; value?: string; onChange?: (text: string) => void }) {
  const { data } = useListRuleFields<RuleFields, Error>({ query: { staleTime: Infinity } })
  const read = readText(value)
  const simple = 'condition' in read ? simpleOf(read.condition) : undefined
  const textId = useId()
  return (
    <div className="cb-condition">
      {simple ? (
        <Guided
          simple={simple}
          fields={data?.items ?? []}
          onChange={(next) => {
            onChange?.(textOf(conditionOf(next)))
          }}
        />
      ) : (
        <p>{'fault' in read ? 'The checks appear here again as soon as the JSON can be read.' : 'This condition has groups inside groups. Change it as JSON.'}</p>
      )}
      <div className="cb-field">
        <label htmlFor={id ?? textId}>The same as JSON</label>
        <Input.TextArea
          id={id ?? textId}
          autoSize={{ minRows: 8, maxRows: 24 }}
          maxLength={20_000}
          spellCheck={false}
          value={value}
          onChange={({ target }) => {
            onChange?.(target.value)
          }}
        />
      </div>
    </div>
  )
}
