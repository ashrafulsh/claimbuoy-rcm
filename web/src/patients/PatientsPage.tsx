import { useState } from 'react'
import { lookUpPatients, type PatientFound, type PatientQuestion } from '../../target/generated/billing'
import { filled, matches } from '../admin/fields'
import { usePracticeInView } from '../session/PracticeSwitch'
import { useSession } from '../session/session'
import { ACTIVE_STATES } from '../setup/words'
import { ButtonLink, DataTable, DayInput, FormField, FormPage, Input, PageHeader, Select, useField, type Column } from '../ui'
import { OLDEST_BIRTH } from './values'

type Way = 'number' | 'memberId' | 'person'

interface Values extends PatientQuestion {
  way: Way
}

const WAYS = [
  { value: 'person', label: 'Last name and birth date' },
  { value: 'memberId', label: 'Member id' },
  { value: 'number', label: 'Patient number' },
]

const COLUMNS: Column<PatientFound>[] = [
  { name: 'name', title: 'Name', type: 'text', width: 240, value: ({ firstName, lastName }) => `${lastName}, ${firstName}`, to: ({ id }) => `/patients/${id}` },
  { name: 'number', title: 'Number', type: 'text', width: 140, value: ({ number }) => number },
  { name: 'born', title: 'Born', type: 'text', width: 90, value: ({ birthYear }) => String(birthYear) },
  { name: 'practice', title: 'Practice', type: 'text', width: 110, value: ({ practiceCode }) => practiceCode },
  { name: 'state', title: 'State', type: 'state', value: ({ status }) => status, states: ACTIVE_STATES },
]

function Asked() {
  const way = useField(['way']) as Way | undefined
  if (way === 'number') {
    return (
      <FormField name="number" label="Patient number" check={matches(/^P\d{8}$/, 'Write P and 8 digits, such as P00000012.')}>
        <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={9} />
      </FormField>
    )
  }
  if (way === 'memberId') {
    return (
      <FormField name="memberId" label="Member id" check={matches(/^[A-Z0-9][A-Z0-9-]{1,29}$/, 'Write the whole member id from the card.')}>
        <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={30} />
      </FormField>
    )
  }
  return (
    <>
      <FormField name="lastName" label="Last name" check={filled('the whole last name')}>
        <Input autoComplete="off" spellCheck={false} maxLength={60} />
      </FormField>
      <FormField name="birthDate" label="Birth date" check={filled('the birth date')}>
        <DayInput min={OLDEST_BIRTH} autoComplete="off" />
      </FormField>
    </>
  )
}

function questionOf({ way, number, memberId, lastName, birthDate }: Values): PatientQuestion {
  if (way === 'number') return { number: number as string }
  if (way === 'memberId') return { memberId: memberId as string }
  return { lastName: (lastName as string).trim(), birthDate: birthDate as string }
}

const FIRST: Partial<Values> = { way: 'person' }

export function PatientsPage() {
  const { may } = useSession()
  const { inView } = usePracticeInView()
  const [found, setFound] = useState<{ items: PatientFound[]; at: number; client: string | undefined }>()

  async function look(values: Values) {
    setFound(undefined)
    const { items } = await lookUpPatients({ ...questionOf(values), ...(inView ? { practiceId: inView.id } : {}) })
    setFound({ items, at: Date.now(), client: inView?.id })
  }

  return (
    <>
      <PageHeader title="Patients" action={may('patient.write') ? <ButtonLink to="/patients/new">Register patient</ButtonLink> : undefined}>
        <span>Names are kept encrypted, so a look-up needs the whole value. Every look is recorded.</span>
      </PageHeader>
      <FormPage<Values> submit="Look up" saved="" refused="Not looked up" initial={FIRST} onSave={look}>
        <div className="cb-pair">
          <FormField name="way" label="Look up by">
            <Select options={WAYS} />
          </FormField>
          <Asked />
        </div>
      </FormPage>
      {found && found.client === inView?.id ? (
        <DataTable
          name="patients"
          label="Patients found"
          answer={{ data: found.items, error: null, isPending: false, dataUpdatedAt: found.at, refetch: () => undefined }}
          columns={COLUMNS}
          rowId={({ id }) => id}
          empty={{ title: 'Nobody found', next: <p>Check the spelling and the client in view{may('patient.write') ? ', or register the patient' : ''}.</p> }}
        />
      ) : null}
    </>
  )
}
