import { useListProviders, type Provider, type ProviderPage as Page } from '../../target/generated/billing'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, PageHeader, useAddress, type Column } from '../ui'
import { ACTIVE_STATES } from './words'

export function ProvidersPage() {
  const { me, may } = useSession()
  const cursor = useAddress().read('cursor')
  const { data, error, isPending, dataUpdatedAt, refetch } = useListProviders<Page, Error>(cursor ? { cursor } : {})
  const practices = new Map(me.practices.map(({ id, name }) => [id, name]))
  const columns: Column<Provider>[] = [
    { name: 'name', title: 'Name', type: 'text', width: 240, value: ({ firstName, lastName }) => `${lastName}, ${firstName}`, to: ({ id }) => `/setup/providers/${id}` },
    { name: 'npi', title: 'NPI', type: 'text', width: 140, value: ({ npi }) => npi },
    { name: 'practice', title: 'Practice', type: 'text', value: ({ practiceId }) => practices.get(practiceId) ?? 'Closed practice' },
    { name: 'taxonomy', title: 'Taxonomy', type: 'text', width: 140, value: ({ taxonomy }) => taxonomy },
    { name: 'state', title: 'State', type: 'state', value: ({ status }) => status, states: ACTIVE_STATES },
  ]
  return (
    <>
      <PageHeader title="Providers" action={may('reference.write') ? <ButtonLink to="/setup/providers/new">Add provider</ButtonLink> : undefined}>
        <span>The people who render the care, by practice. Each one is billed under their own NPI.</span>
      </PageHeader>
      <DataTable
        name="providers"
        label="Providers"
        answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
        next={data?.next}
        columns={columns}
        rowId={({ id }) => id}
        empty={{ title: 'No provider yet', next: may('reference.write') ? <p>Add the people who see patients. A claim needs one.</p> : undefined }}
      />
    </>
  )
}
