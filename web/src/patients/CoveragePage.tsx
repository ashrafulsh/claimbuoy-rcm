import { useNavigate, useParams } from 'react-router'
import { changeCoverage, type Coverage, type CoverageChange } from '../../target/generated/billing'
import { asRead } from '../admin/fields'
import { EligibilitySection } from '../eligibility/EligibilitySection'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ButtonLink, FormField, FormPage, PageHeader, Select, When } from '../ui'
import { CoverageFields } from './CoverageFields'
import { PatientPart } from './patient'
import { coverageFrom, coverageValues, placeOf, RELATIONSHIPS, type CoverageValues } from './values'

const STATES = [
  { value: 'ACTIVE', label: 'In use' },
  { value: 'INACTIVE', label: 'Not in use, entered by mistake' },
]

interface Values {
  content: CoverageValues
  status: CoverageChange['status']
}

const valuesOf = ({ content, status }: Coverage): Values => ({ content: coverageValues(content), status })

function CoverageFacts({ content: { memberId, order, relationship, firstDay, lastDay, subscriber } }: Coverage) {
  return (
    <dl className="cb-facts">
      <dt>Pays</dt>
      <dd>{placeOf(order)}</dd>
      <dt>Member id</dt>
      <dd>{memberId}</dd>
      <dt>Who holds the insurance</dt>
      <dd>{subscriber ? `${subscriber.firstName} ${subscriber.lastName}, ${RELATIONSHIPS[relationship].toLowerCase()}` : RELATIONSHIPS[relationship]}</dd>
      <dt>Valid from</dt>
      <dd>
        <When at={firstDay} />
      </dd>
      <dt>Last day</dt>
      <dd>{lastDay ? <When at={lastDay} /> : 'No end yet'}</dd>
    </dl>
  )
}

export function CoveragePage() {
  const { id = '', coverageId = '' } = useParams()
  const navigate = useNavigate()
  const { may } = useSession()
  return (
    <PatientPart key={coverageId} id={id}>
      {({ patient, coverages }, { newer, changed }) => {
        const coverage = coverages?.items.find(({ head }) => head.id === coverageId)
        if (!coverage) return <EntryNotFound what="coverage" list={`the coverages of ${patient.head.number}`} />
        const writes = may('coverage.write')
        return (
          <>
            <PageHeader
              title={`${coverage.payerName} for ${patient.head.number}`}
              action={writes && coverage.status === 'ACTIVE' ? <ButtonLink to={`/patients/${id}/coverages/new?after=${coverageId}`}>New member id</ButtonLink> : undefined}
            >
              <span>{writes ? 'Correct a mistake here. When the payer sent a new card, begin a new member id, so that older visits keep the old one.' : 'What the insurance card says.'}</span>
            </PageHeader>
            {may('eligibility.read') ? <EligibilitySection key={coverage.head.version} coverage={coverage} changed={changed} /> : null}
            <h2>What the card says</h2>
            {writes ? (
              <FormPage<Values>
                submit="Save coverage"
                saved="Coverage saved"
                initial={valuesOf(coverage)}
                version={coverage.head.version}
                onSave={async ({ content, status }, version) => {
                  await changeCoverage(coverageId, { content: coverageFrom(content), status }, asRead(version))
                  changed()
                  await navigate(`/patients/${id}`)
                }}
                onLoadNewer={async () => {
                  const read = (await newer()).coverages?.items.find(({ head }) => head.id === coverageId)
                  if (!read) throw new Error('This coverage could not be read.')
                  return { values: valuesOf(read), version: read.head.version }
                }}
              >
                <CoverageFields at={['content']} payer={{ id: coverage.content.payerId, name: coverage.payerName }} />
                <FormField name="status" label="State">
                  <Select options={STATES} />
                </FormField>
              </FormPage>
            ) : (
              <CoverageFacts {...coverage} />
            )}
          </>
        )
      }}
    </PatientPart>
  )
}
