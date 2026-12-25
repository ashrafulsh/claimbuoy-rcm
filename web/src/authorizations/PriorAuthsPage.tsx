import { useListPriorAuths, type PriorAuth, type PriorAuthPage, type PriorAuthTab } from '../../target/generated/billing'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { DataTable, PageHeader, Segmented, useAddress, type Column } from '../ui'
import { LIST_COLUMNS } from './words'

const TABS: { value: PriorAuthTab; label: string; empty: string }[] = [
  { value: 'WAITING', label: 'Waiting', empty: 'No request waits for an answer' },
  { value: 'LATE', label: 'Late', empty: 'No payer is late' },
  { value: 'ENDING', label: 'Ends within 14 days', empty: 'No authorization ends within 14 days' },
  { value: 'DENIED', label: 'Denied', empty: 'No request was denied' },
  { value: 'ALL', label: 'All', empty: 'No request yet' },
]
const [FIRST] = TABS as [(typeof TABS)[number]]

const COLUMNS: Column<PriorAuth>[] = [
  ...LIST_COLUMNS.slice(0, 2),
  { name: 'patient', title: 'Patient', type: 'text', width: 220, value: ({ firstName, lastName }) => `${lastName}, ${firstName}`, to: ({ patientId }) => `/patients/${patientId}` },
  ...LIST_COLUMNS.slice(2),
]

export function PriorAuthsPage() {
  const { read, change } = useAddress()
  const client = useClientOfPage()
  const tab = TABS.find(({ value }) => value === read('tab')) ?? FIRST
  const list = useListPriorAuths<PriorAuthPage, Error>({ practiceId: client.practice?.id ?? '', tab: tab.value, ...client.cursor }, { query: { enabled: Boolean(client.practice) } })
  return (
    <>
      <PageHeader title="Prior authorizations">
        <span>What the payers were asked before a service. A new request is written on the page of the patient.</span>
      </PageHeader>
      <ClientChoice
        id="auths-client"
        client={client}
        onChange={() => {
          change({})
        }}
      />
      <Segmented
        aria-label="Which requests"
        className="cb-tabs"
        value={tab.value}
        options={TABS.map(({ value, label }) => ({ value, label }))}
        onChange={(value) => {
          change({ tab: value === FIRST.value ? undefined : value })
        }}
      />
      <DataTable
        name={`prior-auths-${tab.value}`}
        label="Requests"
        answer={{ ...list, data: list.data?.items }}
        columns={COLUMNS}
        rowId={({ id }) => id}
        next={list.data?.next}
        empty={{ title: tab.empty }}
      />
    </>
  )
}
