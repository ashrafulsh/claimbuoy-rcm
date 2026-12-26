import type { ReactNode } from 'react'
import { useParams } from 'react-router'
import {
  Amount,
  AppFrame,
  Button,
  ClaimPassage,
  ConfirmAction,
  DataTable,
  DaysLeft,
  Flex,
  FormField,
  FormPage,
  IdText,
  LedgerTable,
  Input,
  PageHeader,
  PartBoundary,
  StateView,
  StatusTag,
  UiProvider,
  useAddress,
  When,
  type Area,
  type ListAnswer,
} from '../ui'
import { CHANGED_AT, CLAIM_COLUMNS, CLAIM_FILTERS, CLAIM_STATES, CLAIMS, MANY_CLAIMS, WIDE_COLUMNS, type Claim } from './claims'

const FAILURE = { message: 'The billing service did not answer within 3 seconds.', traceId: '4bf92f3577b34da6a3ce929d0e0e4736' }

class Refused extends Error {
  readonly status: number
  readonly faults: { pointer: string; detail: string }[]

  constructor(status: number, message: string, faults: { pointer: string; detail: string }[] = []) {
    super(message)
    this.status = status
    this.faults = faults
  }
}

function nothing() {
  return undefined
}

function Claims({ name, given, more }: { name: string; given: Partial<ListAnswer<Claim>>; more?: Partial<Parameters<typeof DataTable<Claim>>[0]> }) {
  return (
    <DataTable
      name={name}
      label="Claims"
      answer={{ data: undefined, error: null, isPending: false, dataUpdatedAt: Date.parse(CHANGED_AT), refetch: nothing, ...given }}
      columns={CLAIM_COLUMNS}
      rowId={(claim) => claim.id}
      empty={{ title: 'No claims yet', next: <p>A claim appears here when the charges of a visit are complete.</p> }}
      {...more}
    />
  )
}

function Case({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section aria-label={title}>
      <h2>{title}</h2>
      {children}
    </section>
  )
}

function ClaimDetail({ claim }: { claim: Claim }) {
  return (
    <Flex vertical align="start" gap="middle">
      <span className="cb-long-text">{claim.patient}</span>
      <StatusTag state={claim.state} states={CLAIM_STATES} />
      <span>
        Charged <Amount cents={claim.charged} /> to {claim.payer}
      </span>
      <span>
        Last change <When at={claim.changed} />
      </span>
      <ConfirmAction
        action="Void claim"
        object={claim.id}
        effect="The payer is told that this claim no longer counts. This cannot be undone."
        askReason
        onConfirm={() => Promise.resolve()}
      />
    </Flex>
  )
}

function useFound(claims: Claim[]) {
  const { read } = useAddress()
  const search = (read('q') ?? '').toLowerCase()
  const state = read('state')
  return claims.filter((claim) => claim.patient.toLowerCase().includes(search) && (!state || claim.state === state))
}

const DETAIL = { title: (claim: Claim) => `Claim ${claim.id}`, body: (claim: Claim) => <ClaimDetail claim={claim} /> }

function Worklist() {
  return (
    <>
      <PageHeader title="Claims under way" action={<Button type="primary">Submit 14 claims</Button>} />
      <Claims name="worklist" given={{ data: useFound(MANY_CLAIMS.slice(0, 50)) }} more={{ next: 'CB-2026-005051', filters: CLAIM_FILTERS, detail: DETAIL }} />
    </>
  )
}

function DifficultRows() {
  return (
    <>
      <PageHeader title="Difficult rows" />
      <Claims name="difficult" given={{ data: useFound(CLAIMS) }} more={{ next: 'CB-2026-004109', filters: CLAIM_FILTERS, detail: DETAIL }} />
    </>
  )
}

function TableStates() {
  return (
    <>
      <PageHeader title="States of a table" />
      <Case title="Loading">
        <Claims name="loading" given={{ isPending: true }} />
      </Case>
      <Case title="Empty">
        <Claims name="empty" given={{ data: [] }} />
      </Case>
      <Case title="One row">
        <Claims name="one" given={{ data: MANY_CLAIMS.slice(0, 1) }} />
      </Case>
      <Case title="Failed">
        <Claims name="failed" given={{ error: new Error(FAILURE.message) }} />
      </Case>
      <Case title="Old rows after a failure">
        <Claims name="old" given={{ data: MANY_CLAIMS.slice(0, 2), error: new Error(FAILURE.message) }} />
      </Case>
    </>
  )
}

function WideTable() {
  return (
    <>
      <PageHeader title="Long and wide table" />
      <Claims name="wide" given={{ data: MANY_CLAIMS }} more={{ columns: WIDE_COLUMNS }} />
    </>
  )
}

const STEPS = [
  { step: 'charge', day: '2026-11-03', what: 'Charge', cents: 41_850 },
  { step: 'paid', day: '2026-11-24', what: 'Remittance', cents: -30_000 },
  { step: 'back', day: '2026-12-08', what: 'Remittance reversed, because the insurer looked at the claim a second time', cents: 30_000 },
  { step: 'more', day: '2026-12-08', what: 'Remittance', cents: -52_000 },
]

const SIDES = [
  { step: 'owed', day: '2026-11-03', what: '1100 Open at insurers', cents: 999_999_999_999_999 },
  { step: 'charged', day: undefined, what: '4000 Charges', cents: -999_999_999_999_999 },
]

function Sides({ name, rows, running }: { name: string; rows: ((typeof STEPS)[number] | (typeof SIDES)[number])[]; running: boolean }) {
  return (
    <LedgerTable
      name={name}
      label={name}
      answer={{ data: rows, error: null, isPending: false, dataUpdatedAt: Date.parse(CHANGED_AT), refetch: nothing }}
      columns={[
        { name: 'what', title: running ? 'What happened' : 'Account', type: 'text', value: ({ what }) => what },
        { name: 'day', title: 'Date', type: 'time', width: 140, value: ({ day }) => day },
      ]}
      rowId={({ step }) => step}
      cents={({ cents }) => cents}
      sum={running ? 'Open now' : 'Debit less credit'}
      running={running}
      empty={{ title: 'Nothing is booked' }}
    />
  )
}

function Ledger() {
  return (
    <>
      <PageHeader title="Two sides" />
      <Case title="An entry">
        <Sides name="entry" rows={SIDES} running={false} />
      </Case>
      <Case title="A balance that runs below zero">
        <Sides name="balance" rows={STEPS} running />
      </Case>
      <Case title="Nothing booked">
        <Sides name="none" rows={[]} running />
      </Case>
    </>
  )
}

function Broken(): ReactNode {
  throw new Error('This part stops on purpose.')
}

function States() {
  return (
    <>
      <PageHeader title="States of a page" />
      <Case title="Loading">
        <StateView kind="loading" label="Loading the patient" />
      </Case>
      <Case title="Loading a form">
        <StateView kind="loading" shape="form" label="Loading the address" />
      </Case>
      <Case title="Empty">
        <StateView kind="empty" title="No patient has this number">
          <p>Check the number, or search by name.</p>
        </StateView>
      </Case>
      <Case title="Failed">
        <StateView kind="error" title="The patient could not be loaded" failure={FAILURE} onRetry={nothing} />
      </Case>
      <Case title="Not allowed">
        <StateView kind="forbidden" permission="posting.read" />
      </Case>
      <Case title="Old data">
        <StateView kind="old" since={CHANGED_AT} failure={FAILURE} onRetry={nothing} />
      </Case>
      <Case title="A part that stopped">
        <PartBoundary>
          <Broken />
        </PartBoundary>
      </Case>
    </>
  )
}

interface Coverage {
  member: string
  group: string
}

function CoverageForm({ onSave }: { onSave: () => Promise<unknown> }) {
  return (
    <FormPage<Coverage>
      submit="Save coverage"
      saved="Coverage saved."
      initial={{ member: 'LSM 4471 0093', group: 'Harborview Boatworks' }}
      onSave={onSave}
      onLoadNewer={() => Promise.resolve({ values: { member: 'LSM 4471 0094', group: 'Harborview Boatworks' }, version: 2 })}
    >
      <FormField name="member" label="Member number">
        <Input />
      </FormField>
      <FormField name="group" label="Employer or group">
        <Input />
      </FormField>
    </FormPage>
  )
}

function Forms() {
  return (
    <>
      <PageHeader title="Form" />
      <Case title="Refused fields">
        <CoverageForm
          onSave={() =>
            Promise.reject(
              new Refused(422, 'Two fields need a change.', [
                { pointer: '#/member', detail: 'Lakeshore Mutual has no member with this number.' },
                { pointer: '#/group', detail: 'Write the group as on the insurance card.' },
              ]),
            )
          }
        />
      </Case>
      <Case title="Changed by somebody else">
        <CoverageForm onSave={() => Promise.reject(new Refused(412, 'The coverage was saved at 9:14 AM by the front desk. Your text is still here.'))} />
      </Case>
      <Case title="Saved">
        <CoverageForm onSave={() => Promise.resolve()} />
      </Case>
    </>
  )
}

function Values() {
  return (
    <>
      <PageHeader title="Values" />
      <Case title="Amounts">
        <Flex vertical align="end" style={{ width: 200 }}>
          {[111111, 888888, -5258, -0, 0, 999999999999999].map((cents, place) => (
            <Amount key={place} cents={cents} />
          ))}
        </Flex>
      </Case>
      <Case title="Times and days">
        <Flex vertical align="start" gap="small">
          <When at="2026-12-01T04:30:00Z" />
          <When at="2027-07-01T09:30:00Z" />
          <When at="2026-11-30" />
          <When at="next Tuesday" />
        </Flex>
      </Case>
      <Case title="Numbers of things">
        <Flex vertical gap="small">
          <IdText id="CB-2026-004112" />
          <IdText id="019430c2-7a00-7000-8000-00000000beef" />
        </Flex>
      </Case>
      <Case title="The result of a check">
        <div className="cb-verdict">
          <StatusTag state="FAILED" states={{ FAILED: { word: 'No answer from Postgres, Kafka, RabbitMQ and partner, Redis, Search', tone: 'danger' } }} />
        </div>
      </Case>
      <Case title="States of a claim">
        <Flex vertical gap="small">
          {[...Object.keys(CLAIM_STATES), 'SOMETHING_NEW'].map((state) => (
            <StatusTag key={state} state={state} states={CLAIM_STATES} />
          ))}
        </Flex>
      </Case>
    </>
  )
}

const PASSED = [
  'DRAFT',
  'SCRUB_FAILED',
  'READY',
  'SUBMITTED',
  'ACCEPTED_BY_PAYER',
  'REJECTED',
  'ADJUDICATED_PAID',
  'ADJUDICATED_DENIED',
  'CLOSED',
  'VOIDED',
].map((state) => ({ state }))

function Passages() {
  return (
    <>
      <PageHeader title="The way of a claim" />
      <Case title="In a row">
        <DataTable
          name="passages"
          label="Claims"
          answer={{ data: PASSED, error: null, isPending: false, dataUpdatedAt: Date.parse(CHANGED_AT), refetch: nothing }}
          columns={[
            { name: 'state', title: 'State', type: 'text', width: 200, value: ({ state }) => state },
            { name: 'passage', title: 'Passage', type: 'passage', value: ({ state }) => ({ state, due: '2026-12-05', deadline: 'OPEN' }) },
          ]}
          rowId={({ state }) => state}
          empty={{ title: 'No claims yet' }}
          choice={{ label: ({ state }) => `Choose ${state}`, chosen: ['READY'], onChange: nothing }}
        />
      </Case>
      <Case title="On its page">
        <ClaimPassage state="SUBMITTED" due="2026-12-05" deadline="OPEN" times={{ scrubbed: '2026-11-30T15:00:00Z', sent: CHANGED_AT }} />
      </Case>
      <Case title="Rejected">
        <ClaimPassage state="REJECTED" due="2026-11-20" deadline="MISSED" times={{ scrubbed: '2026-11-30T15:00:00Z', sent: CHANGED_AT }} />
      </Case>
      <Case title="Days left">
        <Flex vertical align="start" gap="small">
          {['2027-03-01', '2026-12-05', '2026-12-02', '2026-12-01', '2026-11-30'].map((due) => (
            <DaysLeft key={due} due={due} state="OPEN" dated />
          ))}
          <DaysLeft due="2026-12-05" state="MET" dated />
          <DaysLeft due="2026-12-05" state="CANCELLED" dated />
        </Flex>
      </Case>
    </>
  )
}

function Actions() {
  return (
    <>
      <PageHeader title="Actions" action={<Button type="primary">Post payment</Button>}>
        <span>A page has one main action</span>
      </PageHeader>
      <Case title="Buttons">
        <Flex wrap gap="small">
          <Button>Try again</Button>
          <Button type="link">Clear filters</Button>
          <Button disabled>Not possible now</Button>
        </Flex>
      </Case>
      <Case title="Cannot be undone">
        <ConfirmAction
          action="Void claim"
          object="CB-2026-004112"
          effect="Lakeshore Mutual is told that this claim over $418.50 no longer counts. This cannot be undone."
          askReason
          onConfirm={() => Promise.reject(new Error('The claim was paid a moment ago and can no longer be voided.'))}
        />
      </Case>
    </>
  )
}

const PAGES: Record<string, { area: string; label: string; Page: () => ReactNode }> = {
  worklist: { area: 'Lists', label: 'Worklist', Page: Worklist },
  'difficult-rows': { area: 'Lists', label: 'Difficult rows', Page: DifficultRows },
  'table-states': { area: 'Lists', label: 'States of a table', Page: TableStates },
  'wide-table': { area: 'Lists', label: 'Long and wide table', Page: WideTable },
  ledger: { area: 'Lists', label: 'Two sides', Page: Ledger },
  states: { area: 'Pages', label: 'States of a page', Page: States },
  form: { area: 'Pages', label: 'Form', Page: Forms },
  actions: { area: 'Pages', label: 'Actions', Page: Actions },
  values: { area: 'Values', label: 'Values', Page: Values },
  passage: { area: 'Values', label: 'The way of a claim', Page: Passages },
}

const AREAS: Area[] = ['Lists', 'Pages', 'Values'].map((label) => ({
  label,
  pages: Object.entries(PAGES).flatMap(([name, page]) => (page.area === label ? [{ to: `/dev/ui/${name}`, label: page.label }] : [])),
}))

export function Gallery() {
  const { part = 'worklist' } = useParams()
  const Page = PAGES[part]?.Page ?? Worklist
  return (
    <UiProvider locale="en-US" zone="America/Chicago" user="gallery">
      <AppFrame areas={AREAS} client="Fjordland Family Clinic" search={<Input type="search" aria-label="Find a claim" placeholder="Claim, patient or check number" />} account={<span>Rosa Delgado</span>}>
        <Page key={part} />
      </AppFrame>
    </UiProvider>
  )
}
