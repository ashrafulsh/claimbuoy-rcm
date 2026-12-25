import { useListPriorAuths, type Patient, type PriorAuthPage } from '../../target/generated/billing'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, useAddress } from '../ui'
import { LIST_COLUMNS } from './words'

export function PatientAuths({ patient: { head, practiceId }, isCovered }: { patient: Patient; isCovered: boolean }) {
  const { may } = useSession()
  const cursor = useAddress('auths').read('cursor')
  const list = useListPriorAuths<PriorAuthPage, Error>({ practiceId, patientId: head.id, limit: 10, ...(cursor ? { cursor } : {}) })
  return (
    <section>
      <div className="cb-section-head">
        <h2>Prior authorizations</h2>
        {may('priorauth.write') && isCovered ? <ButtonLink to={`/patients/${head.id}/prior-auths/new`}>New request</ButtonLink> : null}
      </div>
      <DataTable
        name="patient-auths"
        prefix="auths"
        label="Prior authorizations"
        answer={{ ...list, data: list.data?.items }}
        columns={LIST_COLUMNS}
        rowId={({ id }) => id}
        next={list.data?.next}
        empty={{ title: 'No request yet' }}
      />
    </section>
  )
}
