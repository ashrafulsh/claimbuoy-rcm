import { useListPartners, type Partner, type PartnerPage } from '../../target/generated/edi'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, PageHeader, useAddress, type Column } from '../ui'
import { PARTNER_STATES } from './words'

const COLUMNS: Column<Partner>[] = [
  { name: 'name', title: 'Name', type: 'text', value: ({ name }) => name, to: ({ id }) => `/setup/partners/${id}` },
  { name: 'receiver', title: 'Its id', type: 'text', width: 160, value: ({ receiverId }) => receiverId },
  { name: 'contact', title: 'Last contact', type: 'time', width: 190, value: ({ lastContactAt }) => lastContactAt },
  { name: 'trouble', title: 'Trouble', type: 'text', width: 300, value: ({ trouble }) => trouble },
  { name: 'state', title: 'State', type: 'state', width: 130, value: ({ status }) => status, states: PARTNER_STATES },
]

export function PartnersPage() {
  const { may } = useSession()
  const cursor = useAddress().read('cursor')
  const { data, error, isPending, dataUpdatedAt, refetch } = useListPartners<PartnerPage, Error>(cursor ? { cursor } : {})
  return (
    <>
      <PageHeader title="Partners" action={may('edi.partner.write') ? <ButtonLink to="/setup/partners/new">Add partner</ButtonLink> : undefined}>
        <span>The clearinghouses and payers that files go to and come from.</span>
      </PageHeader>
      <DataTable
        name="partners"
        label="Partners"
        answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
        next={data?.next}
        columns={COLUMNS}
        rowId={({ id }) => id}
        empty={{ title: 'No partner yet', next: may('edi.partner.write') ? <p>Add the first partner. Its files are then fetched by themselves.</p> : undefined }}
      />
    </>
  )
}
