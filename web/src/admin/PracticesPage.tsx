import { useListPractices, type Practice, type PracticePage as Page } from '../../target/generated/billing'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, PageHeader, useAddress, type Column, type StateMap } from '../ui'

export const PRACTICE_STATES: StateMap = {
  ACTIVE: { word: 'open', tone: 'good' },
  CLOSED: { word: 'closed', tone: 'quiet' },
}

const COLUMNS: Column<Practice>[] = [
  { name: 'code', title: 'Code', type: 'text', width: 120, value: ({ code }) => code },
  { name: 'name', title: 'Name', type: 'text', value: ({ name }) => name, to: ({ id }) => `/admin/practices/${id}` },
  { name: 'npi', title: 'NPI', type: 'text', width: 140, value: ({ npi }) => npi },
  { name: 'zone', title: 'Time zone', type: 'text', width: 200, value: ({ timeZone }) => timeZone },
  { name: 'state', title: 'State', type: 'state', value: ({ status }) => status, states: PRACTICE_STATES },
]

export function PracticesPage() {
  const { may } = useSession()
  const cursor = useAddress().read('cursor')
  const { data, error, isPending, dataUpdatedAt, refetch } = useListPractices<Page, Error>(cursor ? { cursor } : {})
  return (
    <>
      <PageHeader title="Practices" action={may('practice.write') ? <ButtonLink to="/admin/practices/new">Add practice</ButtonLink> : undefined}>
        <span>The medical groups whose claims you work on.</span>
      </PageHeader>
      <DataTable
        name="practices"
        label="Practices"
        answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
        next={data?.next}
        columns={COLUMNS}
        rowId={({ id }) => id}
        empty={{ title: 'No practice yet', next: may('practice.write') ? <p>Add the first one, then give people access to it.</p> : undefined }}
      />
    </>
  )
}
