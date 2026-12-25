import { useListPayers, type Payer, type PayerPage as Page } from '../../target/generated/billing'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, PageHeader, useAddress, type Column, type Filter } from '../ui'
import { ACTIVE_STATES, PAYER_KINDS } from './words'

const FILTERS: Filter[] = [{ type: 'search', name: 'q', label: 'Name or electronic id' }]

const COLUMNS: Column<Payer>[] = [
  { name: 'name', title: 'Name', type: 'text', value: ({ name }) => name, to: ({ id }) => `/setup/payers/${id}` },
  { name: 'electronicId', title: 'Electronic id', type: 'text', width: 160, value: ({ electronicId }) => electronicId },
  { name: 'kind', title: 'Kind', type: 'text', width: 140, value: ({ kind }) => PAYER_KINDS[kind] },
  { name: 'attachments', title: 'Attachments', type: 'text', width: 140, value: ({ supportsAttachments }) => (supportsAttachments ? 'Electronic' : 'By post') },
  { name: 'state', title: 'State', type: 'state', value: ({ status }) => status, states: ACTIVE_STATES },
]

export function PayersPage() {
  const { may } = useSession()
  const { read } = useAddress()
  const cursor = read('cursor')
  const q = read('q')
  const { data, error, isPending, dataUpdatedAt, refetch } = useListPayers<Page, Error>({ ...(cursor ? { cursor } : {}), ...(q ? { q } : {}) })
  return (
    <>
      <PageHeader title="Payers" action={may('reference.write') ? <ButtonLink to="/setup/payers/new">Add payer</ButtonLink> : undefined}>
        <span>Who pays the claims, and by which rules and dates.</span>
      </PageHeader>
      <DataTable
        name="payers"
        label="Payers"
        answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
        next={data?.next}
        columns={COLUMNS}
        filters={FILTERS}
        rowId={({ id }) => id}
        empty={{ title: 'No payer yet', next: may('reference.write') ? <p>Add the first payer, then its rule for filing and appeals.</p> : undefined }}
      />
    </>
  )
}
