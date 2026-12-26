import { useParams } from 'react-router'
import { changeEstimate, changePatient, type Coverage, type EstimateChange, type Patient, type PatientChange, type PatientCoverages } from '../../target/generated/billing'
import { asRead } from '../admin/fields'
import { PatientAuths } from '../authorizations/PatientAuths'
import { PatientVisits } from '../charges/PatientVisits'
import { useSession } from '../session/session'
import { dayIn } from '../setup/rules'
import { ACTIVE_STATES } from '../setup/words'
import { Amount, ButtonLink, DataTable, DayInput, FormField, FormPage, MoneyInput, PageHeader, Select, StatusTag, useField, When, type Column } from '../ui'
import { PatientPart, type KnownPatient } from './patient'
import { PatientFields } from './PatientFields'
import { COVERAGE_STATES, coverageState, detailsFrom, detailValues, placeOf, RELATIONSHIPS, SEXES, type DetailValues } from './values'

const STATES = [
  { value: 'ACTIVE', label: 'In use' },
  { value: 'INACTIVE', label: 'Not in use, no new visits' },
]

interface Values {
  details: DetailValues
  status: PatientChange['status']
}

type Changed = (saved: Patient) => void
type Newer = () => Promise<KnownPatient>

const valuesOf = ({ details, status }: Patient): Values => ({ details: detailValues(details), status })
const estimateOf = ({ estimateCents, estimateDate }: Patient) => ({ amountCents: estimateCents, date: estimateDate }) as EstimateChange

function columnsFor(patient: string, today: string): Column<Coverage>[] {
  return [
    { name: 'order', title: 'Pays', type: 'text', width: 90, value: ({ content }) => placeOf(content.order) },
    { name: 'payer', title: 'Payer', type: 'text', width: 220, value: ({ payerName }) => payerName, to: ({ head }) => `/patients/${patient}/coverages/${head.id}` },
    { name: 'member', title: 'Member id', type: 'text', width: 160, value: ({ content }) => content.memberId },
    { name: 'holder', title: 'Holder', type: 'text', width: 200, value: ({ content }) => RELATIONSHIPS[content.relationship] },
    { name: 'from', title: 'Valid from', type: 'time', width: 130, value: ({ content }) => content.firstDay },
    { name: 'to', title: 'Last day', type: 'time', width: 130, value: ({ content }) => content.lastDay },
    { name: 'state', title: 'State', type: 'state', value: (coverage) => coverageState(coverage, today), states: COVERAGE_STATES },
  ]
}

function CoverageSection({ patient, coverages: { items, firstDayWithoutAnEarlierOne, firstByBirthday }, today }: { patient: string; coverages: PatientCoverages; today: string }) {
  const { may } = useSession()
  const parent = items.find(({ head }) => head.id === firstByBirthday)
  return (
    <section>
      <div className="cb-section-head">
        <h2>Coverage</h2>
        {may('coverage.write') ? <ButtonLink to={`/patients/${patient}/coverages/new`}>Add coverage</ButtonLink> : null}
      </div>
      {firstDayWithoutAnEarlierOne ? (
        <p>
          From <When at={firstDayWithoutAnEarlierOne} /> a later place in the order is taken and an earlier one is not. Add the payer that pays first, or change the order.
        </p>
      ) : null}
      {parent ? <p>Two parents cover this child. By the birthday rule {parent.payerName} usually pays first, because that birthday comes first in the year. Ask the family, a court order goes before it.</p> : null}
      <DataTable
        name="coverages"
        label="Coverages"
        answer={{ data: items, error: null, isPending: false, dataUpdatedAt: 0, refetch: () => undefined }}
        columns={columnsFor(patient, today)}
        rowId={({ head }) => head.id}
        empty={{ title: 'No coverage', next: <p>The patient pays alone. A good faith estimate can be written below.</p> }}
      />
    </section>
  )
}

function EstimateFields() {
  const amount = useField(['amountCents'])
  const date = useField(['date'])
  return (
    <div className="cb-pair">
      <FormField name="amountCents" label="Estimate, empty for none" check={(value) => (date && !(typeof value === 'number' && value > 0) ? 'Write an amount above zero, or empty both fields.' : undefined)}>
        <MoneyInput />
      </FormField>
      <FormField name="date" label="Given to the patient on" check={(value) => (typeof amount === 'number' && !value ? 'Write the day, or empty both fields.' : undefined)}>
        <DayInput />
      </FormField>
    </div>
  )
}

function EstimateSection({ patient, changed, newer }: { patient: Patient; changed: Changed; newer: Newer }) {
  const { may } = useSession()
  const { estimateCents, estimateDate, head } = patient
  return (
    <section>
      <h2>Good faith estimate</h2>
      {may('patient.write') ? (
        <FormPage<EstimateChange>
          submit="Save estimate"
          saved="Estimate saved"
          initial={estimateOf(patient)}
          version={head.version}
          onSave={async ({ amountCents, date }, version) => {
            const saved = await changeEstimate(head.id, { ...(amountCents ? { amountCents } : {}), ...(date ? { date } : {}) }, asRead(version))
            changed(saved)
            return saved.head.version
          }}
          onLoadNewer={async () => {
            const { patient: read } = await newer()
            return { values: estimateOf(read), version: read.head.version }
          }}
        >
          <EstimateFields />
        </FormPage>
      ) : estimateCents === undefined || !estimateDate ? (
        <p>No estimate yet.</p>
      ) : (
        <p>
          <Amount cents={estimateCents} /> given on <When at={estimateDate} />
        </p>
      )}
    </section>
  )
}

function PatientFacts({ details: { birthDate, sex, phone, email, address, guarantor } }: Patient) {
  const facts = [
    ['Birth date', <When key="born" at={birthDate} />],
    ['Sex on a claim', SEXES[sex]],
    ['Phone', phone],
    ['E-mail', email],
    ['Address', address ? [address.line1, address.line2, address.city, `${address.state} ${address.postalCode}`].filter(Boolean).join(', ') : undefined],
    ['Pays for the patient', guarantor ? `${guarantor.firstName} ${guarantor.lastName}` : 'The patient'],
  ] as const
  return (
    <dl className="cb-facts">
      {facts.map(([name, value]) => (
        <div key={name} className="cb-fact">
          <dt>{name}</dt>
          <dd>{value ?? 'Not given'}</dd>
        </div>
      ))}
    </dl>
  )
}

function DetailSection({ patient, changed, newer }: { patient: Patient; changed: Changed; newer: Newer }) {
  const { may } = useSession()
  return (
    <section>
      <h2>Patient</h2>
      {patient.registeredBecause ? <p>Registered although somebody like this was known: {patient.registeredBecause}</p> : null}
      {may('patient.write') ? (
        <FormPage<Values>
          submit="Save patient"
          saved="Patient saved"
          initial={valuesOf(patient)}
          version={patient.head.version}
          onSave={async ({ details, status }, version) => {
            const saved = await changePatient(patient.head.id, { details: detailsFrom(details), status }, asRead(version))
            changed(saved)
            return saved.head.version
          }}
          onLoadNewer={async () => {
            const { patient: read } = await newer()
            return { values: valuesOf(read), version: read.head.version }
          }}
        >
          <PatientFields />
          <FormField name="status" label="State">
            <Select options={STATES} />
          </FormField>
        </FormPage>
      ) : (
        <PatientFacts {...patient} />
      )}
    </section>
  )
}

export function PatientPage() {
  const { may } = useSession()
  const { id = '' } = useParams()
  return (
    <PatientPart key={id} id={id}>
      {({ patient, coverages }, { newer, changed }) => {
        const today = dayIn(Intl.DateTimeFormat().resolvedOptions().timeZone)
        const { head, details, practiceCode, status } = patient
        const paysAlone = coverages?.items.every((coverage) => coverageState(coverage, today) !== 'now')
        return (
          <>
            <PageHeader title={`${details.firstName} ${details.lastName}`}>
              <p className="cb-facts-line">
                <StatusTag state={status} states={ACTIVE_STATES} />
                <span className="cb-figures">{head.number}</span>
                <span>
                  Born <When at={details.birthDate} />
                </span>
                <span>{practiceCode}</span>
              </p>
            </PageHeader>
            {coverages ? <CoverageSection patient={id} coverages={coverages} today={today} /> : null}
            {may('encounter.read') ? <PatientVisits patient={patient} /> : null}
            {may('priorauth.read') ? <PatientAuths patient={patient} isCovered={coverages?.items.some((one) => ['now', 'later'].includes(coverageState(one, today))) ?? false} /> : null}
            {paysAlone || patient.estimateCents !== undefined ? <EstimateSection patient={patient} changed={changed} newer={newer} /> : null}
            <DetailSection patient={patient} changed={changed} newer={newer} />
          </>
        )
      }}
    </PatientPart>
  )
}
