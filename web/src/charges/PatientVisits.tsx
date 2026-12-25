import { useListEncounters, type EncounterPage, type Patient } from '../../target/generated/billing'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, useAddress } from '../ui'
import { VISIT_COLUMNS } from './words'

export function PatientVisits({ patient: { head, practiceId, status } }: { patient: Patient }) {
  const { may } = useSession()
  const cursor = useAddress('visits').read('cursor')
  const list = useListEncounters<EncounterPage, Error>({ practiceId, patientId: head.id, limit: 10, ...(cursor ? { cursor } : {}) })
  return (
    <section>
      <div className="cb-section-head">
        <h2>Visits</h2>
        {may('encounter.write') && status === 'ACTIVE' ? <ButtonLink to={`/patients/${head.id}/encounters/new`}>New visit</ButtonLink> : null}
      </div>
      <DataTable
        name="patient-visits"
        prefix="visits"
        label="Visits"
        answer={{ ...list, data: list.data?.items }}
        columns={VISIT_COLUMNS}
        rowId={({ id }) => id}
        next={list.data?.next}
        empty={{ title: 'No visit yet' }}
      />
    </section>
  )
}
