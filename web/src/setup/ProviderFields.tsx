import { filled, matches } from '../admin/fields'
import { FormField, Input } from '../ui'

const taxonomy = matches(/^[A-Z0-9]{10}$/, 'Write the 10 letters and digits, or leave it empty.')

export function ProviderFields() {
  return (
    <>
      <FormField name="firstName" label="First name" check={filled('the first name')}>
        <Input autoComplete="off" maxLength={60} />
      </FormField>
      <FormField name="lastName" label="Last name" check={filled('the last name')}>
        <Input autoComplete="off" maxLength={60} />
      </FormField>
      <FormField name="taxonomy" label="Taxonomy, if the payer asks for it" check={(value) => (value ? taxonomy(value) : undefined)}>
        <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={10} />
      </FormField>
    </>
  )
}
