import type { PracticeChange } from '../../target/generated/billing'
import { FormField, Input, Select } from '../ui'
import { filled, matches, picked } from './fields'

const ZONES = Intl.supportedValuesOf('timeZone').map((zone) => ({ value: zone, label: zone.replaceAll('_', ' ') }))

export type PracticeValues = Pick<PracticeChange, 'name' | 'npi' | 'timeZone'>

export function PracticeFields() {
  return (
    <>
      <FormField name="name" label="Name" check={filled('the name')}>
        <Input autoComplete="off" />
      </FormField>
      <FormField name="npi" label="NPI of the group" check={matches(/^\d{10}$/, 'Write the 10 digits of the NPI.')}>
        <Input autoComplete="off" inputMode="numeric" maxLength={10} />
      </FormField>
      <FormField name="timeZone" label="Time zone" check={picked('the time zone')}>
        <Select showSearch optionFilterProp="label" placeholder="Pick a time zone" options={ZONES} />
      </FormField>
    </>
  )
}
