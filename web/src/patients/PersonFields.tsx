import { filled, picked } from '../admin/fields'
import { choices } from '../setup/words'
import { DayInput, FormField, Input, Select } from '../ui'
import { OLDEST_BIRTH, SEXES } from './values'

export function PersonFields({ at, of = '' }: { at: (string | number)[]; of?: string }) {
  return (
    <>
      <div className="cb-pair">
        <FormField name={[...at, 'firstName']} label={`First name${of}`} check={filled('the first name')}>
          <Input autoComplete="off" spellCheck={false} maxLength={60} />
        </FormField>
        <FormField name={[...at, 'lastName']} label={`Last name${of}`} check={filled('the last name')}>
          <Input autoComplete="off" spellCheck={false} maxLength={60} />
        </FormField>
      </div>
      <div className="cb-pair">
        <FormField name={[...at, 'birthDate']} label={`Birth date${of}`} check={filled('the birth date')}>
          <DayInput min={OLDEST_BIRTH} autoComplete="off" />
        </FormField>
        <FormField name={[...at, 'sex']} label={`Sex as a claim says it${of}`} check={picked('the sex, or unknown')}>
          <Select placeholder="Pick one" options={choices(SEXES)} />
        </FormField>
      </div>
    </>
  )
}
