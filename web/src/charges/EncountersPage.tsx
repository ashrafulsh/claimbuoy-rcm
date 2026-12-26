import { useListEncounters, type EncounterPage, type EncounterRow, type EncounterTab } from '../../target/generated/billing'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, PageHeader, Segmented, useAddress, type Column } from '../ui'
import { VISIT_COLUMNS } from './words'

const TABS: { value: EncounterTab; label: string; empty: string }[] = [
  { value: 'OPEN', label: 'Open', empty: 'No visit is open' },
  { value: 'FINAL_TODAY', label: 'Final today', empty: 'No visit was made final today' },
  { value: 'VOID_ASKED', label: 'Asked to take back', empty: 'Nobody asked to take a visit back' },
  { value: 'ALL', label: 'All', empty: 'No visit yet' },
]
const [FIRST] = TABS as [(typeof TABS)[number]]

const COLUMNS: Column<EncounterRow>[] = [
  ...VISIT_COLUMNS.slice(0, 1),
  { name: 'patient', title: 'Patient', type: 'text', width: 220, value: ({ firstName, lastName }) => `${lastName}, ${firstName}`, to: ({ patientId }) => `/patients/${patientId}` },
  ...VISIT_COLUMNS.slice(1),
]

export function EncountersPage() {
  const { may } = useSession()
  const { read, change } = useAddress()
  const client = useClientOfPage()
  const tab = TABS.find(({ value }) => value === read('tab')) ?? FIRST
  const list = useListEncounters<EncounterPage, Error>({ practiceId: client.practice?.id ?? '', tab: tab.value, ...client.cursor }, { query: { enabled: Boolean(client.practice) } })
  return (
    <>
      <PageHeader title="Visits" action={may('encounter.write') ? <ButtonLink to="/encounters/load">Load file</ButtonLink> : undefined}>
        <span>What was done and what is charged for it. A new visit is written on the page of the patient.</span>
      </PageHeader>
      <ClientChoice
        id="visits-client"
        client={client}
        onChange={() => {
          change({})
        }}
      />
      <Segmented
        aria-label="Which visits"
        className="cb-tabs"
        value={tab.value}
        options={TABS.map(({ value, label }) => ({ value, label }))}
        onChange={(value) => {
          change({ tab: value === FIRST.value ? undefined : value })
        }}
      />
      <DataTable
        name={`visits-${tab.value}`}
        label="Visits"
        answer={{ ...list, data: list.data?.items }}
        columns={COLUMNS}
        rowId={({ id }) => id}
        next={list.data?.next}
        empty={{ title: tab.empty }}
      />
    </>
  )
}
