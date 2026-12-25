import { useNavigate, useParams, useSearchParams } from 'react-router'
import { addEncounter } from '../../target/generated/billing'
import { PatientPart } from '../patients/patient'
import { dayIn } from '../setup/rules'
import { FormPage, PageHeader } from '../ui'
import { VisitFacts } from './VisitForm'
import { contentOf, type VisitValues } from './words'

export function NewEncounterPage() {
  const { id = '' } = useParams()
  const parentId = useSearchParams()[0].get('parent')
  const navigate = useNavigate()
  return (
    <PatientPart id={id}>
      {({ patient }) => (
        <>
          <PageHeader title={`${parentId ? 'Late charge' : 'New visit'} for ${patient.details.firstName} ${patient.details.lastName}`}>
            <span>{parentId ? 'The final visit stays as it is. What was missing on it becomes a visit of its own.' : 'Say when, where and by whom. The diagnoses and the lines come next.'}</span>
          </PageHeader>
          <FormPage<VisitValues>
            submit="Open visit"
            saved="Visit opened"
            initial={{ serviceDate: dayIn(Intl.DateTimeFormat().resolvedOptions().timeZone), placeOfService: '11' }}
            onSave={async (values) => {
              const added = await addEncounter({ practiceId: patient.practiceId, patientId: id, ...(parentId ? { parentId } : {}), content: contentOf(values) })
              await navigate(`/encounters/${added.id}`)
            }}
          >
            <VisitFacts practiceId={patient.practiceId} />
          </FormPage>
        </>
      )}
    </PatientPart>
  )
}
