import { filled, matches, picked } from '../admin/fields'
import { PayerChoice } from '../setup/PayerChoice'
import { choices } from '../setup/words'
import { DayInput, FormField, Input, Select, useField } from '../ui'
import { PersonFields } from './PersonFields'
import { PLACES, RELATIONSHIPS } from './values'

interface CoverageFieldsProps {
  at: (string | number)[]
  within?: string[]
  payer?: { id: string; name: string } | undefined
}

export function CoverageFields({ at, within = [], payer }: CoverageFieldsProps) {
  const relationship = useField([...within, ...at, 'relationship'])
  return (
    <>
      <div className="cb-pair">
        <FormField name={[...at, 'payerId']} label="Payer" check={picked('the payer')}>
          <PayerChoice placeholder="Pick a payer" known={payer} />
        </FormField>
        <FormField name={[...at, 'order']} label="Pays">
          <Select options={PLACES} />
        </FormField>
      </div>
      <div className="cb-pair">
        <FormField name={[...at, 'memberId']} label="Member id" check={matches(/^[A-Z0-9][A-Z0-9-]{1,29}$/, 'Write 2 to 30 capital letters, digits or hyphens.')}>
          <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={30} />
        </FormField>
        <FormField name={[...at, 'relationship']} label="Who holds the insurance">
          <Select options={choices(RELATIONSHIPS)} />
        </FormField>
      </div>
      {relationship && relationship !== 'SELF' ? <PersonFields at={[...at, 'subscriber']} of=" of the holder" /> : null}
      <div className="cb-pair">
        <FormField name={[...at, 'firstDay']} label="Valid from" check={filled('the first day')}>
          <DayInput />
        </FormField>
        <FormField name={[...at, 'lastDay']} label="Last day, empty while there is no end">
          <DayInput />
        </FormField>
      </div>
    </>
  )
}
