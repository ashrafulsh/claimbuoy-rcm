import { useNavigate, useParams } from 'react-router'
import { addCoverage, addNextCoverage, type Coverage } from '../../target/generated/billing'
import { asRead } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { FormPage, PageHeader, useAddress } from '../ui'
import { CoverageFields } from './CoverageFields'
import { PatientPart } from './patient'
import { coverageFrom, type CoverageValues } from './values'

const FRESH: CoverageValues = { order: 1, relationship: 'SELF' }

const likeTheOld = ({ content }: Coverage): CoverageValues => ({ ...content, memberId: undefined, firstDay: undefined, lastDay: undefined })

export function NewCoveragePage() {
  const { id = '' } = useParams()
  const navigate = useNavigate()
  const after = useAddress().read('after')
  return (
    <PatientPart key={after} id={id}>
      {({ patient, coverages }, { newer, changed }) => {
        const old = after ? coverages?.items.find(({ head }) => head.id === after) : undefined
        if (after && !old) return <EntryNotFound what="coverage" list={`the coverages of ${patient.head.number}`} />
        return (
          <>
            <PageHeader title={old ? `New member id with ${old.payerName}` : `Add coverage for ${patient.head.number}`}>
              <span>{old ? 'The coverage before ends one day before the new one begins.' : 'On one day each place in the order is taken once.'}</span>
            </PageHeader>
            <FormPage<CoverageValues>
              submit="Add coverage"
              saved="Coverage added"
              initial={old ? likeTheOld(old) : FRESH}
              version={old?.head.version ?? 0}
              onSave={async (values, version) => {
                const wanted = coverageFrom(values)
                await (old ? addNextCoverage(old.head.id, wanted, asRead(version)) : addCoverage(id, wanted))
                changed()
                await navigate(`/patients/${id}`)
              }}
              onLoadNewer={async () => {
                const read = (await newer()).coverages?.items.find(({ head }) => head.id === after)
                if (!read) throw new Error('This coverage could not be read.')
                return { values: likeTheOld(read), version: read.head.version }
              }}
            >
              <CoverageFields at={[]} payer={old ? { id: old.content.payerId, name: old.payerName } : undefined} />
            </FormPage>
          </>
        )
      }}
    </PatientPart>
  )
}
