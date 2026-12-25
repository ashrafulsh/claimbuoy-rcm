import { useState } from 'react'
import { useNavigate } from 'react-router'
import { addPatient, type NewPatient } from '../../target/generated/billing'
import { picked } from '../admin/fields'
import { RequestFailed } from '../api/request'
import { usePracticeInView } from '../session/PracticeSwitch'
import { useSession } from '../session/session'
import { FormField, FormList, FormPage, Input, PageHeader, Select, useField } from '../ui'
import { CoverageFields } from './CoverageFields'
import { PatientFields } from './PatientFields'
import { coverageFrom, detailsFrom, type CoverageValues, type DetailValues } from './values'

const SAME_PERSON = 'urn:claimbuoy:problem:possible-duplicate'
const MOST_COVERAGES = 3

interface Values {
  practiceId: string
  details: DetailValues
  coverages?: CoverageValues[]
  anywayBecause?: string
}

const whoIs = ({ practiceId, details: { lastName, birthDate }, coverages }: NewPatient) =>
  JSON.stringify([practiceId, lastName, birthDate, coverages.map(({ payerId, memberId }) => [payerId, memberId])])

function Coverages() {
  const coverages = (useField(['coverages']) ?? []) as CoverageValues[]
  const free = [1, 2, 3].find((order) => !coverages.some((coverage) => coverage.order === order)) ?? 1
  return (
    <FormList name="coverages" add="Add coverage" most={MOST_COVERAGES} fresh={() => ({ order: free, relationship: 'SELF' })}>
      {(at, remove) => (
        <fieldset className="cb-entry">
          <legend>Coverage {at + 1}</legend>
          <CoverageFields at={[at]} within={['coverages']} />
          {remove}
        </fieldset>
      )}
    </FormList>
  )
}

export function NewPatientPage() {
  const { me } = useSession()
  const { inView } = usePracticeInView()
  const navigate = useNavigate()
  const [warnedOf, setWarnedOf] = useState<string>()
  const [initial] = useState<Partial<Values>>(() => {
    const only = inView ?? (me.practices.length === 1 ? me.practices[0] : undefined)
    return { ...(only ? { practiceId: only.id } : {}), details: {}, coverages: [{ order: 1, relationship: 'SELF' }] }
  })

  async function add({ practiceId, details, coverages = [], anywayBecause }: Values) {
    const wanted = { practiceId, details: detailsFrom(details), coverages: coverages.map(coverageFrom) }
    const person = whoIs(wanted)
    const because = person === warnedOf ? anywayBecause?.trim() : undefined
    try {
      const { id } = await addPatient({ ...wanted, ...(because ? { anywayBecause: because } : {}) })
      await navigate(`/patients/${id}`)
    } catch (refused) {
      if (refused instanceof RequestFailed && refused.type === SAME_PERSON) setWarnedOf(person)
      throw refused
    }
  }

  return (
    <>
      <PageHeader title="Register patient">
        <span>Take the names, the birth date and the member id from the card. Remove the coverage for a patient who pays alone.</span>
      </PageHeader>
      <FormPage<Values> submit={warnedOf ? 'Create anyway' : 'Register patient'} saved="Patient registered" initial={initial} onSave={add}>
        {warnedOf ? (
          <FormField name="anywayBecause" label="Why this is another person, kept with the record">
            <Input autoComplete="off" maxLength={200} />
          </FormField>
        ) : null}
        <FormField name="practiceId" label="Practice, stays for good" check={picked('the practice')}>
          <Select placeholder="Pick a practice" options={me.practices.map(({ id, code, name }) => ({ value: id, label: `${code} ${name}` }))} />
        </FormField>
        <PatientFields />
        <Coverages />
      </FormPage>
    </>
  )
}
