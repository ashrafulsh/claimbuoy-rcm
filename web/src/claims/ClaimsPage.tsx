import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useNavigate } from 'react-router'
import {
  getListClaimsQueryKey,
  sendClaims,
  useListClaimRejects,
  useListClaims,
  type ClaimPage,
  type ClaimRejectGroup,
  type ClaimRejects,
  type ClaimRow,
  type ClaimsSent,
  type ClaimsToSend,
  type ClaimView,
} from '../../target/generated/billing'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { useSession } from '../session/session'
import { ActionButton, Button, ConfirmAction, DataTable, PageHeader, Segmented, useAddress, type Column } from '../ui'
import { fixOf } from './rejects'
import { CLAIM_STATES, REJECTED_OR_DENIED, STAGES, TASKS } from './words'

const VIEWS: { value: ClaimView; label: string; empty: string }[] = [
  { value: 'READY', label: 'Ready', empty: 'No claim waits to be sent' },
  { value: 'TO_FIX', label: 'To fix', empty: 'No claim is stopped by a rule' },
  { value: 'ON_THE_WAY', label: 'On the way', empty: 'No claim is on the way' },
  { value: 'REJECTED', label: 'Rejected', empty: 'No claim was rejected' },
  { value: 'NO_ANSWER', label: 'No answer after 7 days', empty: 'Every claim sent more than 7 days ago has an answer' },
  { value: 'FILING_NEAR', label: 'Filing limit near', empty: 'No filing limit ends within 30 days' },
  { value: 'NEEDS_PERSON', label: 'Needs a person', empty: 'No claim waits for a person' },
  { value: 'ALL', label: 'All', empty: 'No claim yet. One is made when a visit is made final.' },
]
const [FIRST] = VIEWS as [(typeof VIEWS)[number]]

const COLUMNS: Column<ClaimRow>[] = [
  { name: 'patient', title: 'Patient', type: 'text', width: 200, value: ({ firstName, lastName }) => `${lastName}, ${firstName}`, to: ({ id }) => `/claims/${id}` },
  { name: 'day', title: 'Date of service', type: 'time', width: 130, value: ({ serviceDate }) => serviceDate },
  { name: 'payer', title: 'Payer', type: 'text', value: ({ payerName }) => payerName },
  { name: 'state', title: 'State', type: 'state', width: 190, value: ({ state }) => state, states: CLAIM_STATES },
  { name: 'passage', title: 'Passage', type: 'passage', value: ({ state, dueOn, deadline }) => ({ state, due: dueOn, deadline }) },
  { name: 'charge', title: 'Charge', type: 'amount', value: ({ chargeCents }) => chargeCents },
  { name: 'expected', title: 'Expected', type: 'amount', value: ({ expectedCents }) => expectedCents },
]
const TASK: Column<ClaimRow> = { name: 'task', title: 'What to look at', type: 'text', width: 280, value: ({ task }) => (task ? TASKS[task] : null) }

const GROUPS: Column<ClaimRejectGroup>[] = [
  { name: 'reason', title: 'Reason', type: 'text', value: ({ reason }) => reason, to: ({ code }) => `?view=REJECTED&reason=${encodeURIComponent(code)}` },
  { name: 'stage', title: 'Turned away at', type: 'text', width: 190, value: ({ stage }) => STAGES[stage] },
  { name: 'claims', title: 'Claims', type: 'number', unit: '', width: 90, value: ({ claims }) => claims },
  { name: 'charge', title: 'Charge', type: 'amount', value: ({ chargeCents }) => chargeCents },
]

const REJECTED = (may: (permission: string) => boolean): Column<ClaimRow>[] => [
  ...COLUMNS.filter(({ name }) => !['state', 'charge', 'expected'].includes(name)),
  { name: 'reason', title: 'Reason', type: 'text', width: 360, value: ({ reject }) => reject?.reason },
  { name: 'fix', title: 'Fix', type: 'text', width: 220, value: (row) => fixOf(row, may)?.label ?? 'See the claim', to: (row) => fixOf(row, may)?.to ?? `/claims/${row.id}` },
]

function Reasons({ practiceId, chosen, showAll }: { practiceId: string; chosen: string | null; showAll: () => void }) {
  const groups = useListClaimRejects<ClaimRejects, Error>({ practiceId }, { query: { enabled: Boolean(practiceId) } })
  return (
    <>
      <p className="cb-muted">{REJECTED_OR_DENIED}</p>
      <section>
        <h2>By reason</h2>
        <DataTable
          name="claim-rejects"
          label="Reasons"
          answer={{ ...groups, data: groups.data?.items }}
          columns={GROUPS}
          rowId={({ stage, code }) => `${stage} ${code}`}
          empty={{ title: 'No claim was rejected' }}
        />
      </section>
      <div className="cb-section-head">
        <h2>{chosen ? 'Claims with this reason' : 'All rejected claims'}</h2>
        {chosen ? <Button onClick={showAll}>Show all</Button> : null}
      </div>
    </>
  )
}

const counted = (claims: number) => (claims === 1 ? '1 claim' : `${String(claims)} claims`)

function Outcome({ batches, skipped }: ClaimsSent) {
  return (
    <div role="status">
      {batches.length > 0 ? (
        <>
          <p>These batches are on their way:</p>
          <ul>
            {batches.map(({ id, payerName, claims }) => (
              <li key={id}>
                <Link to={`/claims/batches/${id}`}>
                  {counted(claims)} to {payerName}
                </Link>
              </li>
            ))}
          </ul>
        </>
      ) : null}
      {skipped.length > 0 ? <p>{counted(skipped.length)} not sent, because somebody else sent or changed them a moment ago.</p> : null}
    </div>
  )
}

function Sending({ practiceId, chosen, onSent }: { practiceId: string; chosen: string[]; onSent: (sent: ClaimsSent) => Promise<unknown> }) {
  const send = async (wish: Omit<ClaimsToSend, 'practiceId'>) => onSent(await sendClaims({ practiceId, ...wish }))
  return (
    <div className="cb-table-tools">
      <ActionButton action={chosen.length === 0 ? 'Submit' : `Submit ${counted(chosen.length)}`} running="Handing them over" disabled={chosen.length === 0} onAct={() => send({ claimIds: chosen })} />
      <ConfirmAction
        action="Submit all that are ready"
        object="up to 5,000 claims"
        effect="Every claim of this client that is ready leaves, the oldest first, also those on the next pages."
        danger={false}
        onConfirm={() => send({ allReady: true })}
      />
    </div>
  )
}

export function ClaimsPage() {
  const { may } = useSession()
  const { read, change } = useAddress()
  const goTo = useNavigate()
  const queries = useQueryClient()
  const client = useClientOfPage()
  const [marked, setMarked] = useState<string[]>([])
  const [outcome, setOutcome] = useState<ClaimsSent>()
  const view = VIEWS.find(({ value }) => value === read('view')) ?? FIRST
  const practiceId = client.practice?.id ?? ''
  const isRejected = view.value === 'REJECTED'
  const reason = isRejected ? read('reason') : null
  const list = useListClaims<ClaimPage, Error>({ practiceId, view: view.value, ...(reason ? { rejectCode: reason } : {}), ...client.cursor }, { query: { enabled: Boolean(client.practice) } })
  const items = list.data?.items
  const sends = view.value === 'READY' && may('claim.write')
  const chosen = marked.filter((id) => items?.some((claim) => claim.id === id))

  async function sent(answer: ClaimsSent) {
    setMarked([])
    await queries.invalidateQueries({ queryKey: [getListClaimsQueryKey()[0]] })
    const [only, ...others] = answer.batches
    if (only && others.length === 0 && answer.skipped.length === 0) await goTo(`/claims/batches/${only.id}`)
    else setOutcome(answer)
  }

  return (
    <>
      <PageHeader title="Claims">
        <span>Every final visit that a payer pays for, from the check to the last posting.</span>
      </PageHeader>
      <ClientChoice
        id="claims-client"
        client={client}
        onChange={() => {
          change({ reason: undefined })
        }}
      />
      <Segmented
        aria-label="Which claims"
        className="cb-tabs"
        value={view.value}
        options={VIEWS.map(({ value, label }) => ({ value, label }))}
        onChange={(value) => {
          setOutcome(undefined)
          change({ view: value === FIRST.value ? undefined : value, reason: undefined })
        }}
      />
      {outcome ? <Outcome {...outcome} /> : null}
      {sends && items?.length ? <Sending practiceId={practiceId} chosen={chosen} onSent={sent} /> : null}
      {isRejected ? (
        <Reasons
          practiceId={practiceId}
          chosen={reason}
          showAll={() => {
            change({ reason: undefined })
          }}
        />
      ) : null}
      <DataTable
        name={`claims-${view.value}`}
        label="Claims"
        answer={{ ...list, data: items }}
        columns={isRejected ? REJECTED(may) : view.value === 'NEEDS_PERSON' ? [...COLUMNS, TASK] : COLUMNS}
        rowId={({ id }) => id}
        next={list.data?.next}
        empty={{ title: view.empty }}
        choice={sends ? { label: ({ firstName, lastName, serviceDate }) => `Choose ${lastName}, ${firstName}, ${serviceDate}`, chosen, onChange: setMarked } : undefined}
      />
    </>
  )
}
