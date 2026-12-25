import type { PayerChange } from '../../target/generated/billing'
import { filled, matches, picked } from '../admin/fields'
import { Checkbox, FormField, Input, Select } from '../ui'
import { choices, PAYER_KINDS } from './words'

interface TickProps {
  id?: string
  value?: boolean
  onChange?: (value: boolean) => void
  children: string
}

export function Tick({ id, value = false, onChange, children }: TickProps) {
  return (
    <Checkbox id={id} checked={value} onChange={({ target }) => onChange?.(target.checked)}>
      {children}
    </Checkbox>
  )
}

export type PayerValues = Omit<PayerChange, 'status'>

export function PayerFields() {
  return (
    <>
      <FormField name="name" label="Name" check={filled('the name')}>
        <Input autoComplete="off" maxLength={60} />
      </FormField>
      <FormField name="kind" label="Kind" check={picked('the kind')}>
        <Select placeholder="Pick a kind" options={choices(PAYER_KINDS)} />
      </FormField>
      <FormField name="claimFilingIndicator" label="Claim filing indicator" check={matches(/^[A-Z0-9]{1,2}$/, 'Write 1 or 2 capital letters or digits.')}>
        <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={2} />
      </FormField>
      <FormField name="supportsAttachments" label="Attachments">
        <Tick>Takes attachments electronically</Tick>
      </FormField>
    </>
  )
}
