import { useNavigate, useParams, useSearchParams } from 'react-router'
import { addEncounter, useGetEncounter, type Encounter } from '../../target/generated/billing'
import { PatientPart } from '../patients/patient'
import { useSession } from '../session/session'
import { dayIn } from '../setup/rules'
import { FormPage, PageHeader, StateView } from '../ui'
import { VisitFacts } from './VisitForm'
import { contentOf, type VisitValues } from './words'

export function NewEncounterPage() {
  const { id = '' } = useParams()
  const parentId = useSearchParams()[0].get('parent')
  const navigate = useNavigate()
  const { practices } = useSession().me
  const { data: first, error, isLoading, refetch } = useGetEncounter<Encounter, Error>(parentId ?? '', { query: { enabled: Boolean(parentId) } })
  if (isLoading) return <StateView kind="loading" shape="form" label="Loading the visit" />
  if (error) return <StateView kind="error" title="The first visit could not be loaded" failure={error} onRetry={refetch} />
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
            initial={
              first
                ? { serviceDate: first.serviceDate, placeOfService: first.placeOfService, providerId: first.providerId }
                : { serviceDate: dayIn(practices.find((one) => one.id === patient.practiceId)?.timeZone), placeOfService: '11' }
            }
            onSave={async (values) => {
              const added = await addEncounter({ practiceId: patient.practiceId, patientId: id, ...(parentId ? { parentId } : {}), content: contentOf(values) })
              await navigate(`/encounters/${added.id}`)
            }}
          >
            <VisitFacts practiceId={patient.practiceId} {...(first ? { known: { id: first.providerId, name: first.providerName } } : {})} />
          </FormPage>
        </>
      )}
    </PatientPart>
  )
}
