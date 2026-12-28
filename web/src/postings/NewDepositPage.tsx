import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { addDeposit, getListDepositsQueryKey, type NewDeposit } from '../../target/generated/ledger'
import { matches, picked } from '../admin/fields'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { ButtonLink, DayInput, FormField, FormPage, Input, MoneyInput, PageHeader } from '../ui'

const LONGEST = 50

export function NewDepositPage() {
  const cache = useQueryClient()
  const navigate = useNavigate()
  const client = useClientOfPage()

  async function add({ reference, ...rest }: Omit<NewDeposit, 'practiceId'>) {
    const { state } = await addDeposit({ ...rest, reference: reference.trim(), practiceId: client.practice?.id ?? '' })
    void cache.invalidateQueries({ queryKey: getListDepositsQueryKey().slice(0, 1) })
    await navigate(state === 'MATCHED' ? '/posting/deposits?tab=MATCHED' : '/posting/deposits')
  }

  return (
    <>
      <PageHeader title="Add deposit" action={<ButtonLink to="/posting/deposits/load">Load file</ButtonLink>}>
        <span>Write what the statement of the bank says.</span>
      </PageHeader>
      <ClientChoice id="deposit-client" client={client} onChange={() => undefined} />
      <FormPage<Omit<NewDeposit, 'practiceId'>> submit="Add deposit" saved="Deposit added" onSave={add}>
        <FormField name="depositDate" label="Day on the account" check={picked('the day')}>
          <DayInput />
        </FormField>
        <FormField name="cents" label="Amount" check={(value) => (typeof value === 'number' && value > 0 ? undefined : 'Write an amount above zero.')}>
          <MoneyInput />
        </FormField>
        <FormField name="reference" label="Number at the bank" check={matches(/\S/, 'Write the number the bank shows.')}>
          <Input autoComplete="off" spellCheck={false} maxLength={LONGEST} />
        </FormField>
      </FormPage>
    </>
  )
}
