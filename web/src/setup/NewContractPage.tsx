import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { addContract, getListContractsQueryKey, useGetContract, type Contract, type NewContract } from '../../target/generated/billing'
import { picked } from '../admin/fields'
import { useSession } from '../session/session'
import { FormField, PageHeader, Select, StateView, useAddress } from '../ui'
import { ContractForm, FIRST_TERM } from './ContractForm'
import { PayerChoice } from './PayerChoice'
import { contentOf, valuesOf, type ContractValues } from './prices'

type Values = ContractValues & Pick<NewContract, 'practiceId' | 'payerId'>

export function NewContractPage() {
  const { me } = useSession()
  const client = useQueryClient()
  const navigate = useNavigate()
  const from = useAddress().read('from') ?? ''
  const { data: earlier, error, refetch } = useGetContract<Contract, Error>(from, { query: { enabled: Boolean(from) } })

  async function add(values: Values) {
    const { practiceId, payerId } = earlier?.head ?? values
    const { head } = await addContract({ practiceId, payerId, ...contentOf(values) })
    void client.invalidateQueries({ queryKey: getListContractsQueryKey() })
    await navigate(`/setup/contracts/${head.id}`)
  }

  if (from && error) return <StateView kind="error" title="The version before could not be loaded" failure={error} onRetry={refetch} />
  if (from && !earlier) return <StateView kind="loading" shape="form" label="Loading the version before" />
  return (
    <>
      <PageHeader title={earlier ? `Next version of ${earlier.head.name}` : 'Add contract'}>
        <span>{earlier ? 'The terms are copied. The version in use keeps the days before the new first day.' : 'It is saved as a draft and prices nothing until you put it in use.'}</span>
      </PageHeader>
      <ContractForm<Values>
        submit="Save as draft"
        saved="Draft saved"
        initial={earlier ? { ...valuesOf(earlier), firstDay: undefined, lastDay: undefined } : { reductions: '100, 50', terms: [FIRST_TERM] }}
        payer={earlier?.head.payerId}
        names={earlier?.feeScheduleNames}
        onSave={add}
        before={
          earlier ? undefined : (
            <>
              <FormField name="practiceId" label="Practice, stays for good" check={picked('the practice')}>
                <Select placeholder="Pick a practice" options={me.practices.map(({ id, code, name }) => ({ value: id, label: `${code} ${name}` }))} />
              </FormField>
              <FormField name="payerId" label="Payer, stays for good" check={picked('the payer')}>
                <PayerChoice placeholder="Pick a payer" />
              </FormField>
            </>
          )
        }
      />
    </>
  )
}
