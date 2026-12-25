import { useListContracts, type ContractHead, type ContractPage as Page } from '../../target/generated/billing'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, PageHeader, useAddress, type Column } from '../ui'
import { CONTRACT_STATES } from './prices'

export const CONTRACT_COLUMNS: Column<ContractHead>[] = [
  { name: 'name', title: 'Contract', type: 'text', value: ({ name }) => name, to: ({ id }) => `/setup/contracts/${id}` },
  { name: 'version', title: 'Version', type: 'number', unit: '', width: 100, value: ({ version }) => version },
  { name: 'practice', title: 'Practice', type: 'text', width: 110, value: ({ practiceCode }) => practiceCode },
  { name: 'payer', title: 'Payer', type: 'text', value: ({ payerName }) => payerName },
  { name: 'first', title: 'From', type: 'time', width: 130, value: ({ firstDay }) => firstDay },
  { name: 'last', title: 'To', type: 'time', width: 130, value: ({ lastDay }) => lastDay },
  { name: 'state', title: 'State', type: 'state', width: 180, value: ({ status }) => status, states: CONTRACT_STATES },
]

export function ContractsPage() {
  const { me, may } = useSession()
  const { read } = useAddress()
  const cursor = read('cursor')
  const practiceId = read('practice')
  const writes = may('contract.write')
  const { data, error, isPending, dataUpdatedAt, refetch } = useListContracts<Page, Error>({ ...(cursor ? { cursor } : {}), ...(practiceId ? { practiceId } : {}) })
  return (
    <>
      <PageHeader title="Contracts" action={writes ? <ButtonLink to="/setup/contracts/new">Add contract</ButtonLink> : undefined}>
        <span>What each payer agreed to pay a practice. The expected price of every claim comes from here.</span>
      </PageHeader>
      <DataTable
        name="contracts"
        label="Contracts"
        answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
        next={data?.next}
        columns={CONTRACT_COLUMNS}
        filters={[{ type: 'choice', name: 'practice', label: 'Practice', without: 'All practices', options: me.practices.map(({ id, code, name }) => ({ value: id, label: `${code} ${name}` })) }]}
        rowId={({ id }) => id}
        empty={{ title: 'No contract yet', next: writes ? <p>Load the fee schedule of a payer first, then write the contract that uses it.</p> : undefined }}
      />
    </>
  )
}
