import { keepPreviousData } from '@tanstack/react-query'
import { useListPayers, type PayerPage } from '../../target/generated/billing'
import { filled, matches } from '../admin/fields'
import { useSession } from '../session/session'
import { FormField, Input, InputNumber, Select } from '../ui'

const EXCHANGE_ID = /^[A-Z0-9]{2,15}$/
const EXCHANGE_FAULT = 'Write 2 to 15 capital letters or digits.'
const SECRET = /^[!-~]{16,200}$/
const MOST_PAYERS = 100

function paced(value: unknown) {
  return typeof value === 'number' && value >= 30 && value <= 3600 ? undefined : 'Write 30 to 3600 seconds.'
}

function secretOrKept(value: unknown) {
  return !value || SECRET.test(value as string) ? undefined : 'Write 16 to 200 signs without a space.'
}

interface PayersChoiceProps {
  id?: string
  value?: string[]
  onChange?: (payers: string[]) => void
}

function PayersChoice({ id, value = [], onChange }: PayersChoiceProps) {
  const { data } = useListPayers<PayerPage, Error>({ limit: MOST_PAYERS }, { query: { placeholderData: keepPreviousData } })
  return (
    <Select
      id={id}
      mode="multiple"
      optionFilterProp="label"
      placeholder="Pick payers"
      value={value}
      options={data?.items.map((payer) => ({ value: payer.id, label: payer.name })) ?? []}
      onChange={(payers: string[]) => onChange?.(payers)}
    />
  )
}

export function PartnerFields({ isNew }: { isNew: boolean }) {
  const { may } = useSession()
  return (
    <>
      <FormField name="name" label="Name" check={filled('the name')}>
        <Input autoComplete="off" maxLength={60} />
      </FormField>
      <FormField name="address" label="Address of our mailbox" check={filled('the address')}>
        <Input autoComplete="off" spellCheck={false} maxLength={200} />
      </FormField>
      <FormField name="secret" label={isNew ? 'Key that signs both ways' : 'New key, empty to keep the one in use'} check={isNew ? matches(SECRET, 'Write 16 to 200 signs without a space.') : secretOrKept}>
        <Input type="password" autoComplete="new-password" maxLength={200} />
      </FormField>
      <div className="cb-pair">
        <FormField name="senderId" label="Our id in the envelope" check={matches(EXCHANGE_ID, EXCHANGE_FAULT)}>
          <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={15} />
        </FormField>
        <FormField name="receiverId" label="Id of the partner" check={matches(EXCHANGE_ID, EXCHANGE_FAULT)}>
          <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={15} />
        </FormField>
      </div>
      {may('reference.read') ? (
        <FormField name="payerIds" label="Payers behind this partner">
          <PayersChoice />
        </FormField>
      ) : null}
      <FormField name="pollSeconds" label="Seconds between two looks into the mailbox" check={paced}>
        <InputNumber min={30} max={3600} precision={0} />
      </FormField>
    </>
  )
}
