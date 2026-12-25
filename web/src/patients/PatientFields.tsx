import { FormField, Input, useField } from '../ui'
import { PersonFields } from './PersonFields'
import type { DetailValues } from './values'

const PHONE = /^\D*(\d\D*){10}$/
const EMAIL = /^[^\s@]+@[^\s@]+$/

const optional = (pattern: RegExp, fault: string) => (value: unknown) => (!value || pattern.test(value as string) ? undefined : fault)

export function PatientFields() {
  const { address, guarantor } = (useField(['details']) ?? {}) as DetailValues
  const needed = (part: object | undefined, pattern: RegExp, fault: string) => (value: unknown) =>
    Object.values(part ?? {}).some(Boolean) && !pattern.test((value as string | undefined) ?? '') ? fault : undefined
  return (
    <>
      <PersonFields at={['details']} />
      <div className="cb-pair">
        <FormField name={['details', 'phone']} label="Phone" check={optional(PHONE, 'Write 10 digits, or leave it empty.')}>
          <Input autoComplete="off" inputMode="tel" maxLength={20} />
        </FormField>
        <FormField name={['details', 'email']} label="E-mail" check={optional(EMAIL, 'Write an e-mail address, or leave it empty.')}>
          <Input autoComplete="off" inputMode="email" maxLength={165} />
        </FormField>
      </div>
      <fieldset className="cb-entry">
        <legend>Address for statements</legend>
        <FormField name={['details', 'address', 'line1']} label="Street and number" check={needed(address, /\S/, 'Write the street, or leave the whole address empty.')}>
          <Input autoComplete="off" maxLength={55} />
        </FormField>
        <FormField name={['details', 'address', 'line2']} label="Second line">
          <Input autoComplete="off" maxLength={55} />
        </FormField>
        <div className="cb-pair">
          <FormField name={['details', 'address', 'city']} label="City" check={needed(address, /\S/, 'Write the city.')}>
            <Input autoComplete="off" maxLength={30} />
          </FormField>
          <FormField name={['details', 'address', 'state']} label="State" check={needed(address, /^[A-Z]{2}$/, 'Write 2 capital letters.')}>
            <Input autoComplete="off" autoCapitalize="characters" maxLength={2} />
          </FormField>
          <FormField name={['details', 'address', 'postalCode']} label="ZIP code" check={needed(address, /^\d{5}(\d{4})?$/, 'Write 5 or 9 digits.')}>
            <Input autoComplete="off" inputMode="numeric" maxLength={9} />
          </FormField>
        </div>
      </fieldset>
      <fieldset className="cb-entry">
        <legend>Who pays for the patient, empty when the patient does</legend>
        <div className="cb-pair">
          <FormField name={['details', 'guarantor', 'firstName']} label="First name of who pays" check={needed(guarantor, /\S/, 'Write the first name.')}>
            <Input autoComplete="off" spellCheck={false} maxLength={60} />
          </FormField>
          <FormField name={['details', 'guarantor', 'lastName']} label="Last name of who pays" check={needed(guarantor, /\S/, 'Write the last name.')}>
            <Input autoComplete="off" spellCheck={false} maxLength={60} />
          </FormField>
        </div>
      </fieldset>
    </>
  )
}
