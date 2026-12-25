import { useQueryClient } from '@tanstack/react-query'
import { Link, useParams } from 'react-router'
import {
  activateContract,
  changeContract,
  endContract,
  getGetContractQueryKey,
  getListContractsQueryKey,
  getListFeeSchedulesQueryKey,
  useGetContract,
  useListContracts,
  type Contract,
  type ContractEnd,
  type ContractPage as Versions,
  type ContractTerm,
} from '../../target/generated/billing'
import { asRead, filled, isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ActionButton, ButtonLink, DataTable, DayInput, FormField, FormPage, PageHeader, StateView, StatusTag, When, type Column } from '../ui'
import { ContractForm } from './ContractForm'
import { CONTRACT_COLUMNS } from './ContractsPage'
import { CONTRACT_STATES, contentOf, priceOf, reductionsOf, valuesOf, type ContractValues } from './prices'

const termColumns = (names: Contract['feeScheduleNames']): Column<ContractTerm>[] => [
  { name: 'priority', title: 'Priority', type: 'number', unit: '', width: 100, value: ({ priority }) => priority },
  { name: 'codes', title: 'Codes', type: 'text', value: ({ codes }) => codes.join(', ') },
  { name: 'price', title: 'Pays', type: 'text', value: (term) => priceOf(term, names) },
  { name: 'limit', title: 'Limit', type: 'text', width: 200, value: ({ lesserOfCharge }) => (lesserOfCharge ? 'Not above the charge' : undefined) },
  { name: 'group', title: 'Reduced group', type: 'text', width: 140, value: ({ multipleProcedureGroup }) => multipleProcedureGroup },
]

function History({ practiceId, payerId }: Contract['head']) {
  const { data, error, isPending, dataUpdatedAt, refetch } = useListContracts<Versions, Error>({ practiceId, payerId, limit: 100 })
  return (
    <DataTable
      name="contract-versions"
      label="Versions of this contract"
      answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
      columns={CONTRACT_COLUMNS.filter(({ name }) => name !== 'practice' && name !== 'payer')}
      rowId={({ id }) => id}
      empty={{ title: 'No version yet' }}
    />
  )
}

export function ContractPage() {
  const { id = '' } = useParams()
  return <OneContract key={id} id={id} />
}

function OneContract({ id }: { id: string }) {
  const { may } = useSession()
  const client = useQueryClient()
  const { data: contract, error, isPending, dataUpdatedAt, refetch } = useGetContract<Contract, Error>(id)

  function changed(next: Contract) {
    client.setQueryData(getGetContractQueryKey(id), next)
    void client.invalidateQueries({ queryKey: getListContractsQueryKey() })
    void client.invalidateQueries({ queryKey: getListFeeSchedulesQueryKey() })
    return next.head.revision
  }

  async function newer() {
    const { data } = await refetch({ throwOnError: true })
    if (!data) throw new Error('This contract could not be read.')
    return data
  }

  if (isPending) return <StateView kind="loading" shape="form" label="Loading the contract" />
  if (!contract) {
    return isMissing(error) ? (
      <EntryNotFound what="contract" list="the contracts" />
    ) : (
      <StateView kind="error" title="This contract could not be loaded" failure={error} onRetry={refetch} />
    )
  }
  const { head, reductions, terms, feeScheduleNames } = contract
  const writes = may('contract.write')
  const isDraft = head.status === 'DRAFT'
  return (
    <>
      <PageHeader title={head.name} action={writes && !isDraft ? <ButtonLink to={`/setup/contracts/new?from=${id}`}>Write next version</ButtonLink> : undefined}>
        <p className="cb-facts-line">
          <StatusTag state={head.status} states={CONTRACT_STATES} />
          <span>Version {head.version}</span>
          <span>{head.practiceCode}</span>
          <span>{head.payerName}</span>
        </p>
      </PageHeader>
      <dl className="cb-facts">
        <dt>Dates of service</dt>
        <dd>
          <When at={head.firstDay} /> {head.lastDay ? <>to <When at={head.lastDay} /></> : 'on'}
        </dd>
        <dt>Several procedures in a group</dt>
        <dd>{reductionsOf(reductions)}</dd>
        <dt>Rounding</dt>
        <dd>Once for each line, half a cent goes up</dd>
      </dl>
      {head.status === 'ACTIVE' ? (
        <p>
          <Link to={`/setup/contracts/${id}/try`}>Try a price</Link>
        </p>
      ) : null}
      <section>
        <h2>Terms</h2>
        <p>The first term that covers a code sets its price.</p>
        <DataTable
          name="contract-terms"
          label="Terms"
          answer={{ data: terms, error: null, isPending: false, dataUpdatedAt, refetch }}
          columns={termColumns(feeScheduleNames)}
          rowId={({ priority }) => String(priority)}
          empty={{ title: 'No term yet' }}
        />
      </section>
      {writes && isDraft ? (
        <>
          <section>
            <h2>Use the contract</h2>
            <p>
              Once in use it prices dates of service from <When at={head.firstDay} /> on and does not change any more. A version in use now keeps the days before.
            </p>
            <ActionButton action="Use this contract" running="Switching" onAct={async () => changed(await activateContract(id, asRead(head.revision)))} />
          </section>
          <section>
            <h2>Change the draft</h2>
            <ContractForm<ContractValues>
              submit="Save draft"
              saved="Draft saved"
              initial={valuesOf(contract)}
              version={head.revision}
              payer={head.payerId}
              names={feeScheduleNames}
              onSave={async (values, version) => changed(await changeContract(id, contentOf(values), asRead(version)))}
              onLoadNewer={async () => {
                const read = await newer()
                return { values: valuesOf(read), version: read.head.revision }
              }}
            />
          </section>
        </>
      ) : null}
      {writes && head.status === 'ACTIVE' ? (
        <section>
          <h2>End the contract</h2>
          <FormPage<ContractEnd>
            submit="Set the last day"
            saved="Last day saved"
            initial={head.lastDay ? { lastDay: head.lastDay } : {}}
            version={head.revision}
            onSave={async (end, version) => changed(await endContract(id, end, asRead(version)))}
            onLoadNewer={async () => {
              const read = await newer()
              return { values: read.head.lastDay ? { lastDay: read.head.lastDay } : {}, version: read.head.revision }
            }}
          >
            <FormField name="lastDay" label="Last day of service that it pays" check={filled('the last day')}>
              <DayInput />
            </FormField>
          </FormPage>
        </section>
      ) : null}
      <section>
        <h2>Versions</h2>
        <History {...head} />
      </section>
    </>
  )
}
