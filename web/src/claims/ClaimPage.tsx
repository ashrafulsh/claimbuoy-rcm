import { useQueryClient } from '@tanstack/react-query'
import { useState, type ReactNode } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import {
  closeClaimTask,
  correctClaim,
  getGetClaimQueryKey,
  scrubClaim,
  sendClaims,
  useGetClaim,
  voidClaim,
  type Claim,
  type ClaimBatch,
  type ClaimDeadline,
  type ClaimEvent,
  type ClaimLine,
  type ClaimSubmission,
} from '../../target/generated/billing'
import { asRead, isMissing } from '../admin/fields'
import { RequestFailed } from '../api/request'
import { VisitBalance } from '../ledger/VisitBalance'
import { ClaimPostings } from '../postings/ClaimPostings'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ActionButton, Amount, ButtonLink, ClaimPassage, ConfirmAction, DataTable, DaysLeft, PageHeader, Segmented, StateView, stationTimes, StatusTag, useAddress, When, type Column } from '../ui'
import { NO_PRICE } from '../setup/prices'
import { PayerAnswers } from './PayerAnswers'
import { fixOf } from './rejects'
import { CLAIM_STATES, FREQUENCIES, happened, LIMITS, REJECTED_OR_DENIED, STAGE_MEANING, STAGES, SUBMISSION_STATES, TASKS } from './words'

const BETWEEN_READS = 3_000
const MOST_READS = 100
const LONGEST_REASON = 200
const DECIDED = ['ADJUDICATED_PAID', 'ADJUDICATED_PARTIAL', 'ADJUDICATED_DENIED', 'CLOSED']
const CHECKED_AGAIN = ['DRAFT', 'SCRUB_FAILED', 'REJECTED']
const TAKES_NO_CORRECTION = 'urn:claimbuoy:problem:appeal-instead'

const LINES: Column<ClaimLine>[] = [
  { name: 'code', title: 'Code', type: 'text', width: 160, value: ({ code, modifiers }) => [code, ...modifiers].join(' ') },
  { name: 'units', title: 'Units', type: 'number', unit: '', width: 90, value: ({ units }) => units },
  { name: 'charge', title: 'Charge', type: 'amount', value: ({ chargeCents }) => chargeCents },
  { name: 'expected', title: 'Expected', type: 'amount', value: ({ price }) => price.expectedCents },
  { name: 'why', title: 'Price', type: 'text', value: ({ price }) => (price.reason ? NO_PRICE[price.reason] : 'By contract') },
]

const SUBMISSIONS: Column<ClaimSubmission>[] = [
  { name: 'at', title: 'Handed over', type: 'time', value: ({ at }) => at, to: ({ batchId }) => `/claims/batches/${batchId}` },
  { name: 'kind', title: 'As', type: 'text', width: 140, value: ({ frequency }) => FREQUENCIES[frequency] },
  { name: 'state', title: 'State', type: 'state', width: 190, value: ({ state }) => state, states: SUBMISSION_STATES },
  { name: 'number', title: 'Our number', type: 'id', width: 230, value: ({ controlNumber }) => controlNumber },
]

const EVENTS: Column<ClaimEvent & { place: number }>[] = [
  { name: 'at', title: 'Time', type: 'time', width: 220, value: ({ at }) => at },
  { name: 'what', title: 'What happened', type: 'text', width: 300, value: happened },
  { name: 'reason', title: 'Why', type: 'text', value: ({ reason }) => reason },
]

const asList = <Row,>(data: Row[]) => ({ data, error: null, isPending: false, dataUpdatedAt: 0, refetch: () => undefined })

function Facts({ claim }: { claim: Claim }) {
  const { head, payerClaimNumber, deadlines } = claim
  const facts: [string, ReactNode][] = [
    ['Payer', head.payerName],
    ['Number of the payer', payerClaimNumber],
    ['Charge', <Amount key="charge" cents={head.chargeCents} />],
    ['Expected', head.expectedCents === undefined ? 'Not known, because a line has no price in a contract' : <Amount cents={head.expectedCents} />],
    ...deadlines.map((limit: ClaimDeadline): [string, ReactNode] => [`Filing limit, ${LIMITS[limit.kind].toLowerCase()}`, <DaysLeft key={limit.kind} due={limit.dueOn} state={limit.state} dated />]),
  ]
  return (
    <dl className="cb-facts">
      {facts
        .filter(([, value]) => value !== undefined)
        .map(([name, value]) => (
          <div key={name} className="cb-fact">
            <dt>{name}</dt>
            <dd>{value}</dd>
          </div>
        ))}
    </dl>
  )
}

function Again({ claim, sent }: { claim: Claim; sent: (batch: ClaimBatch) => Promise<unknown> }) {
  const { head, version } = claim
  const [mayBeNew, setMayBeNew] = useState(false)
  const object = `${head.lastName}, ${head.serviceDate}`
  return (
    <section>
      <h2>Is the claim wrong?</h2>
      <p>Correct the record of the patient or the coverage first. The payer then gets the whole claim again.</p>
      <div className="cb-pair">
        <ConfirmAction
          action="Send corrected"
          object={object}
          effect="The payer replaces the claim that it decided with this one."
          askReason
          longest={LONGEST_REASON}
          danger={false}
          onConfirm={async (reason) => {
            try {
              await sent(await correctClaim(head.id, { reason }, asRead(version)))
            } catch (failure) {
              if (failure instanceof RequestFailed && failure.type === TAKES_NO_CORRECTION) setMayBeNew(true)
              throw failure
            }
          }}
        />
        {mayBeNew ? (
          <ConfirmAction
            action="Send as a new claim"
            object={object}
            effect="Only when the payer asked for a new claim. Without that it is denied as sent twice."
            askReason
            longest={LONGEST_REASON}
            onConfirm={async (reason) => sent(await correctClaim(head.id, { reason, payerAskedForNewClaim: true }, asRead(version)))}
          />
        ) : null}
        <ConfirmAction
          action="Take back"
          object={object}
          effect="The payer is told that this claim no longer counts, and takes back what it paid."
          askReason
          longest={LONGEST_REASON}
          onConfirm={async (reason) => sent(await voidClaim(head.id, { reason }, asRead(version)))}
        />
      </div>
    </section>
  )
}

function Next({ claim, changed }: { claim: Claim; changed: () => Promise<unknown> }) {
  const goTo = useNavigate()
  const { head, practiceId } = claim
  const open = async ({ id }: Pick<ClaimBatch, 'id'>) => {
    await changed()
    await goTo(`/claims/batches/${id}`)
  }
  return (
    <>
      {head.state === 'READY' ? (
        <ActionButton
          action="Submit"
          running="Handing it over"
          onAct={async () => {
            const { batches } = await sendClaims({ practiceId, claimIds: [head.id] })
            if (batches[0]) await open(batches[0])
          }}
        />
      ) : null}
      {CHECKED_AGAIN.includes(head.state) ? (
        <ActionButton
          action="Check again"
          running="Checking"
          onAct={async () => {
            await scrubClaim(head.id)
            await changed()
          }}
        />
      ) : null}
      {DECIDED.includes(head.state) ? <Again claim={claim} sent={open} /> : null}
    </>
  )
}

function Task({ claim, changed }: { claim: Claim; changed: () => Promise<unknown> }) {
  const { may } = useSession()
  const { head, taskReason, version } = claim
  if (!head.task) return null
  return (
    <section>
      <h2>{TASKS[head.task]}</h2>
      {taskReason ? <p dir="auto">{taskReason}</p> : null}
      {may('claim.write') ? (
        <ConfirmAction
          action="I have seen this"
          object={`${head.lastName}, ${head.serviceDate}`}
          effect="The claim leaves the list of those that wait for a person."
          askReason
          longest={LONGEST_REASON}
          danger={false}
          onConfirm={async (note) => {
            await closeClaimTask(head.id, { note }, asRead(version))
            await changed()
          }}
        />
      ) : null}
    </section>
  )
}

function Rejected({ head }: { head: Claim['head'] }) {
  const { may } = useSession()
  const { reject } = head
  if (!reject) return null
  const fix = fixOf(head, may)
  return (
    <section>
      <h2>Rejected: {STAGES[reject.stage].toLowerCase()}</h2>
      <p dir="auto">{reject.reason}</p>
      <p>
        {STAGE_MEANING[reject.stage]} {fix ? <Link to={fix.to}>{fix.label}</Link> : null}
      </p>
      <p className="cb-muted">{REJECTED_OR_DENIED}</p>
    </section>
  )
}

function Whole({ claim, changed }: { claim: Claim; changed: () => Promise<unknown> }) {
  const { may } = useSession()
  const { head, lines, submissions, events, changedSince } = claim
  return (
    <>
      <Task claim={claim} changed={changed} />
      <Rejected head={head} />
      <section aria-label="Where the claim is">
        <ClaimPassage state={head.state} due={head.dueOn} deadline={head.deadline} times={stationTimes(events)} />
        {head.state === 'SCRUB_FAILED' ? (
          <p>
            A rule stops this claim. <Link to={`/encounters/${head.encounterId}`}>See what to repair on the visit</Link>
          </p>
        ) : null}
        {changedSince ? <p>The record changed since this claim was sent. The payer has what was sent, not what the record says now.</p> : null}
        <Facts claim={claim} />
        {may('claim.write') ? <Next claim={claim} changed={changed} /> : null}
      </section>
      <section>
        <h2>Lines</h2>
        <DataTable name="claim-lines" label="Lines" answer={asList(lines)} columns={LINES} rowId={({ id }) => id} empty={{ title: 'No line' }} />
      </section>
      <section>
        <h2>Sent to the payer</h2>
        <DataTable name="claim-submissions" label="Submissions" answer={asList(submissions)} columns={SUBMISSIONS} rowId={({ id }) => id} empty={{ title: 'Not sent yet' }} />
      </section>
      {submissions.length > 0 ? <PayerAnswers head={head} /> : null}
      <section>
        <h2>History</h2>
        <DataTable
          name="claim-events"
          label="History"
          answer={asList(events.map((event, place) => ({ ...event, place })).reverse())}
          columns={EVENTS}
          rowId={({ place }) => String(place)}
          empty={{ title: 'Nothing happened yet' }}
        />
      </section>
    </>
  )
}

export function ClaimPage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const { read, change } = useAddress()
  const queries = useQueryClient()
  const { data: claim, error, isPending, refetch } = useGetClaim<Claim, Error>(id, {
    query: { refetchInterval: ({ state }) => (!state.error && (state.data as Claim | undefined)?.head.state === 'QUEUED' && state.dataUpdateCount < MOST_READS ? BETWEEN_READS : false) },
  })
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the claim" />
  if (!claim) {
    return isMissing(error) ? <EntryNotFound what="claim" list="the claims" /> : <StateView kind="error" title="This claim could not be loaded" failure={error} onRetry={refetch} />
  }
  const { head } = claim
  const part = may('posting.read') && read('part') === 'balance' ? 'balance' : 'claim'
  const changed = () => queries.invalidateQueries({ queryKey: getGetClaimQueryKey(id) })
  return (
    <>
      <PageHeader title={`Claim for ${head.firstName} ${head.lastName}`} action={may('encounter.read') ? <ButtonLink to={`/encounters/${head.encounterId}`}>Open visit</ButtonLink> : undefined}>
        <p className="cb-facts-line">
          <span aria-live="polite">
            <StatusTag state={head.state} states={CLAIM_STATES} />
          </span>
          <Link to={`/patients/${head.patientId}`}>{head.patientNumber}</Link>
          <When at={head.serviceDate} />
        </p>
      </PageHeader>
      {error ? <StateView kind="error" title="This claim could not be read again" failure={error} onRetry={refetch} /> : null}
      {may('posting.read') ? (
        <Segmented
          aria-label="Part of the claim"
          className="cb-tabs"
          value={part}
          options={[
            { value: 'claim', label: 'Claim' },
            { value: 'balance', label: 'Balance' },
          ]}
          onChange={(value) => {
            change({ part: value === 'balance' ? value : undefined })
          }}
        />
      ) : null}
      {part === 'balance' ? (
        <>
          <ClaimPostings practiceId={claim.practiceId} claimId={head.id} />
          <VisitBalance practiceId={claim.practiceId} encounterId={head.encounterId} />
        </>
      ) : (
        <Whole claim={claim} changed={changed} />
      )}
    </>
  )
}
