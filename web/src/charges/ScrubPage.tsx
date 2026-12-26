import { useCountScrubFindings, useListScrubFindings, type ScrubFindingPage, type ScrubFindingRow, type ScrubGroup, type ScrubGroups } from '../../target/generated/billing'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { useSession } from '../session/session'
import { Button, DataTable, PageHeader, ReasonText, useAddress, type Column, type StateMap } from '../ui'
import { repairOf } from './findings'
import { VISIT_STATES } from './words'

const SEVERITIES: StateMap = {
  ERROR: { word: 'stops', tone: 'danger' },
  WARNING: { word: 'warns', tone: 'attention' },
}

const GROUPS: Column<ScrubGroup>[] = [
  { name: 'severity', title: 'Weight', type: 'state', width: 110, value: ({ severity }) => severity, states: SEVERITIES },
  { name: 'code', title: 'Rule', type: 'text', width: 130, value: ({ code }) => code, to: ({ code }) => `?rule=${code}` },
  { name: 'name', title: 'What it looks at', type: 'text', value: ({ name }) => name },
  { name: 'count', title: 'Findings', type: 'number', unit: '', width: 110, value: ({ count }) => count },
]

const FINDINGS: Column<ScrubFindingRow>[] = [
  { name: 'severity', title: 'Weight', type: 'state', width: 110, value: ({ severity }) => severity, states: SEVERITIES },
  { name: 'message', title: 'Finding', type: 'text', value: ({ message }) => message },
  { name: 'patient', title: 'Patient', type: 'text', width: 200, value: ({ firstName, lastName }) => `${lastName}, ${firstName}`, to: ({ patientId }) => `/patients/${patientId}` },
  { name: 'payer', title: 'Payer', type: 'text', width: 200, value: ({ payerName }) => payerName },
  { name: 'day', title: 'Date of service', type: 'time', width: 140, value: ({ serviceDate }) => serviceDate, to: ({ encounterId }) => `/encounters/${encounterId}` },
  { name: 'state', title: 'Visit', type: 'state', width: 120, value: ({ state }) => state, states: VISIT_STATES },
]

export function ScrubPage() {
  const { may } = useSession()
  const { read, change } = useAddress()
  const client = useClientOfPage()
  const practiceId = client.practice?.id ?? ''
  const query = { enabled: Boolean(client.practice) }
  const rule = read('rule') ?? ''
  const groups = useCountScrubFindings<ScrubGroups, Error>({ practiceId }, { query })
  const list = useListScrubFindings<ScrubFindingPage, Error>({ practiceId, ...(rule ? { code: rule } : {}), ...client.cursor }, { query })
  const showAll = () => {
    change({ rule: undefined, open: undefined })
  }
  return (
    <>
      <PageHeader title="Claim check">
        <span>What the rules found on the newest check of each visit. Pick a rule to see only its findings.</span>
      </PageHeader>
      <ClientChoice id="scrub-client" client={client} onChange={showAll} />
      <section>
        <h2>By rule</h2>
        <DataTable
          name="scrub-groups"
          label="Rules with findings"
          answer={{ ...groups, data: groups.data?.items }}
          columns={GROUPS}
          rowId={({ code, severity }) => `${code} ${severity}`}
          empty={{ title: 'No rule found anything' }}
        />
      </section>
      <section>
        <div className="cb-section-head">
          <h2>{rule ? `Findings of ${rule}` : 'All findings'}</h2>
          {rule ? <Button onClick={showAll}>Show all</Button> : null}
        </div>
        <DataTable
          name="scrub-findings"
          label="Findings"
          answer={{ ...list, data: list.data?.items }}
          columns={FINDINGS}
          rowId={({ id }) => id}
          next={list.data?.next}
          empty={{ title: 'Nothing to repair' }}
          detail={{
            title: ({ firstName, lastName }) => `${firstName} ${lastName}`,
            body: (row) => <ReasonText weight={row.severity} message={row.message} fix={row.fix} repair={repairOf(row, may) ?? { label: 'Open visit', to: `/encounters/${row.encounterId}` }} />,
          }}
        />
      </section>
    </>
  )
}
