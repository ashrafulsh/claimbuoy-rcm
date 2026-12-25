import type { ReactNode } from 'react'
import { useListFeeSchedules, type Contract, type ContractTerm, type FeeSchedulePage, type PriceMethod } from '../../target/generated/billing'
import { filled, matches, picked } from '../admin/fields'
import { DayInput, FormField, FormList, FormPage, Input, InputNumber, MoneyInput, Select, useField } from '../ui'
import { Tick } from './PayerFields'
import { METHODS, type ContractValues } from './prices'
import { choices } from './words'

const PERCENT = matches(/^\d{1,3}(\.\d{1,4})?$/, 'Write a percent such as 110 or 62.5.')
const number = (value: unknown) => (typeof value === 'number' ? undefined : 'Write a number.')
const money = (value: unknown) => (typeof value === 'number' ? undefined : 'Write an amount.')
const codes = (value: unknown) => (Array.isArray(value) && value.length > 0 ? undefined : 'Write codes such as ZZ101, beginnings such as ZZ3*, or * for all.')
const group = (value: unknown) => (!value || /^[A-Z0-9]{1,10}$/.test(value as string) ? undefined : 'Write up to 10 capital letters or digits.')
const reductions = matches(/^\s*\d{1,3}(\.\d{1,4})?([\s,]+\d{1,3}(\.\d{1,4})?){0,4}\s*$/, 'Write 1 to 5 percents with commas between them, such as 100, 50.')

interface Offer {
  payer: string | undefined
  names: Contract['feeScheduleNames'] | undefined
}

function ScheduleChoice({ id, value, offer: { payer, names }, onChange }: { id?: string; value?: string; offer: Offer; onChange?: (schedule: string) => void }) {
  const { data, isFetching } = useListFeeSchedules<FeeSchedulePage, Error>({ limit: 100, ...(payer ? { payerId: payer } : {}) }, { query: { enabled: Boolean(payer) } })
  const options = data?.items.map((schedule) => ({ value: schedule.id, label: `${schedule.name} ${schedule.version}` })) ?? []
  const other = value && !options.some((option) => option.value === value) ? [{ value, label: names?.[value] ?? (data ? 'Not of this payer, pick another' : 'Loading') }] : []
  return (
    <Select
      id={id}
      showSearch
      optionFilterProp="label"
      disabled={!payer}
      placeholder={payer ? 'Pick a fee schedule' : 'Pick the payer first'}
      notFoundContent={isFetching ? 'Searching' : 'This payer has no fee schedule yet'}
      value={value}
      options={[...other, ...options]}
      onChange={onChange}
    />
  )
}

function Price({ at, offer }: { at: number; offer: Offer }) {
  const method = useField(['terms', at, 'method']) as PriceMethod | undefined
  if (method === 'FLAT') {
    return (
      <FormField name={[at, 'flatCents']} label="Amount for each unit" check={money}>
        <MoneyInput />
      </FormField>
    )
  }
  return (
    <div className="cb-pair">
      {method === 'FEE_SCHEDULE' ? (
        <FormField name={[at, 'feeScheduleId']} label="Fee schedule" check={picked('the fee schedule')}>
          <ScheduleChoice offer={offer} />
        </FormField>
      ) : null}
      <FormField name={[at, 'percent']} label="Percent" check={PERCENT}>
        <Input autoComplete="off" inputMode="decimal" suffix="%" maxLength={8} />
      </FormField>
    </div>
  )
}

function TermFields({ at, offer, remove }: { at: number; offer: Offer; remove: ReactNode }) {
  return (
    <fieldset className="cb-entry">
      <legend>Term {at + 1}</legend>
      <div className="cb-pair">
        <FormField name={[at, 'priority']} label="Priority, the lowest is asked first" check={number}>
          <InputNumber min={1} max={9999} precision={0} />
        </FormField>
        <FormField name={[at, 'method']} label="Pays">
          <Select options={choices(METHODS)} />
        </FormField>
      </div>
      <FormField name={[at, 'codes']} label="For these codes, ZZ3* for a beginning, * for all" check={codes}>
        <Select mode="tags" open={false} suffixIcon={null} tokenSeparators={[',', ' ']} />
      </FormField>
      <Price at={at} offer={offer} />
      <FormField name={[at, 'multipleProcedureGroup']} label="Group reduced from the second procedure on, empty for none" check={group}>
        <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={10} />
      </FormField>
      <FormField name={[at, 'lesserOfCharge']} label="Limit">
        <Tick>Never more than the charge</Tick>
      </FormField>
      {remove}
    </fieldset>
  )
}

export const FIRST_TERM: Omit<ContractTerm, 'codes'> & { codes: string[] } = { priority: 10, codes: ['*'], method: 'FEE_SCHEDULE', percent: '100', lesserOfCharge: true }

interface ContractFormProps<V extends ContractValues> {
  submit: string
  saved: string
  initial: Partial<V>
  version?: number
  payer?: string
  names?: Contract['feeScheduleNames']
  before?: ReactNode
  onSave: (values: V, version: number) => Promise<unknown>
  onLoadNewer?: () => Promise<{ values: Partial<V>; version: number }>
}

function Terms({ payer, names }: Offer) {
  const chosen = useField(['payerId']) as string | undefined
  const terms = useField(['terms']) as ContractTerm[] | undefined
  return (
    <FormList name="terms" add="Add term" most={200} fresh={() => ({ ...FIRST_TERM, priority: Math.max(0, ...(terms ?? []).map(({ priority }) => priority)) + 10 })}>
      {(at, remove) => <TermFields at={at} offer={{ payer: payer ?? chosen, names }} remove={remove} />}
    </FormList>
  )
}

export function ContractForm<V extends ContractValues>({ payer, names, before, ...form }: ContractFormProps<V>) {
  return (
    <FormPage<V> {...form}>
      {before}
      <FormField name="name" label="Name of the contract" check={filled('the name')}>
        <Input autoComplete="off" maxLength={60} />
      </FormField>
      <div className="cb-pair">
        <FormField name="firstDay" label="First day of service" check={filled('the first day')}>
          <DayInput />
        </FormField>
        <FormField name="lastDay" label="Last day, empty while there is no end">
          <DayInput />
        </FormField>
      </div>
      <FormField name="reductions" label="Percent of the first, second and later procedure of a group" check={reductions}>
        <Input autoComplete="off" inputMode="decimal" />
      </FormField>
      <Terms payer={payer} names={names} />
    </FormPage>
  )
}
