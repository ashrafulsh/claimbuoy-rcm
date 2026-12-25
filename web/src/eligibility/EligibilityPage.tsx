import { useState } from 'react'
import { useListPlannedVisits, removePlannedVisit, type PlannedVisit, type PlannedVisitPage } from '../../target/generated/billing'
import { usePracticeInView } from '../session/PracticeSwitch'
import { useSession } from '../session/session'
import { dayIn } from '../setup/rules'
import { ButtonLink, ConfirmAction, DataTable, DayInput, PageHeader, Select, useAddress, type Column } from '../ui'
import { CHECK_STATES, meaningOf } from './words'

const COLUMNS: Column<PlannedVisit>[] = [
  { name: 'state', title: 'Coverage', type: 'state', width: 180, value: ({ check }) => check?.state ?? 'NONE', states: CHECK_STATES },
  { name: 'patient', title: 'Patient', type: 'text', width: 220, value: ({ firstName, lastName }) => `${lastName}, ${firstName}`, to: ({ patientId, coverageId }) => `/patients/${patientId}/coverages/${coverageId}` },
  { name: 'number', title: 'Number', type: 'text', width: 120, value: ({ patientNumber }) => patientNumber },
  { name: 'payer', title: 'Payer', type: 'text', width: 220, value: ({ payerName }) => payerName },
  { name: 'copay', title: 'Copayment', type: 'amount', value: ({ check }) => check?.copayCents },
  { name: 'left', title: 'Deductible left', type: 'amount', width: 140, value: ({ check }) => check?.deductibleLeftCents },
  { name: 'at', title: 'Asked', type: 'time', width: 210, value: ({ check }) => check?.requestedAt },
]

function dayAfter(day: string) {
  const next = new Date(`${day}T00:00:00Z`)
  next.setUTCDate(next.getUTCDate() + 1)
  return next.toISOString().slice(0, 10)
}

export function EligibilityPage() {
  const { me, may } = useSession()
  const { inView } = usePracticeInView()
  const { read, change } = useAddress()
  const [other, setOther] = useState<string>()
  const practice = inView ?? me.practices.find(({ id }) => id === other) ?? me.practices[0]
  const date = read('date') ?? dayAfter(dayIn(Intl.DateTimeFormat().resolvedOptions().timeZone))
  const cursor = read('cursor') ?? undefined
  const [mark, setMark] = useState({ cursor, of: practice?.id })
  if (mark.cursor !== cursor) setMark({ cursor, of: practice?.id })
  const list = useListPlannedVisits<PlannedVisitPage, Error>({ practiceId: practice?.id ?? '', date, ...(cursor && mark.of === practice?.id ? { cursor } : {}) }, { query: { enabled: Boolean(practice) } })
  const writes = may('eligibility.write')

  return (
    <>
      <PageHeader title="Eligibility" action={writes ? <ButtonLink to="/eligibility/load">Load list</ButtonLink> : undefined}>
        <span>Planned visits of a day, those with a problem first. The coverages are checked every night.</span>
      </PageHeader>
      <div className="cb-pair">
        <div className="cb-field">
          <label htmlFor="visits-day">Day of the visits</label>
          <DayInput
            id="visits-day"
            value={date}
            onChange={(day) => {
              change(day ? { date: day } : {})
            }}
          />
        </div>
        {inView || me.practices.length < 2 ? null : (
          <div className="cb-field">
            <label htmlFor="visits-client">Client</label>
            <Select
              id="visits-client"
              value={practice?.id ?? ''}
              options={me.practices.map(({ id, code, name }) => ({ value: id, label: `${name} (${code})` }))}
              onChange={(id: string) => {
                setOther(id)
                change({ date })
              }}
            />
          </div>
        )}
      </div>
      <DataTable
        name="planned-visits"
        label="Planned visits"
        answer={{ ...list, data: list.data?.items }}
        columns={COLUMNS}
        rowId={({ id }) => id}
        next={list.data?.next}
        empty={{ title: 'No visit is planned on this day', next: writes ? <p>Load the list of the day, or plan a visit on the page of a coverage.</p> : undefined }}
        detail={{
          title: ({ patientNumber }) => `Visit of ${patientNumber}`,
          body: (visit) => (
            <>
              <p>{visit.check ? meaningOf(visit.check) : 'The payer was not asked about this coverage yet.'}</p>
              {writes ? (
                <ConfirmAction
                  action="Remove visit"
                  object={visit.patientNumber}
                  effect="The visit leaves this list and its coverage is not checked for it any more. The checks stay."
                  onConfirm={async () => {
                    await removePlannedVisit(visit.id)
                    await list.refetch()
                  }}
                />
              ) : null}
            </>
          ),
        }}
      />
    </>
  )
}
