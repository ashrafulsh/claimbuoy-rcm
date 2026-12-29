import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { approveRequest, getListApprovalsQueryKey, refuseRequest, useListApprovals, type ApprovalPage, type ApprovalRequest, type ApprovalState } from '../../target/generated/ledger'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { useSession } from '../session/session'
import { Amount, ConfirmAction, DataTable, PageHeader, StatusTag, useAddress, When, type Column, type Filter } from '../ui'
import { APPROVAL_STATES, ASKED } from './words'

const COLUMNS: Column<ApprovalRequest>[] = [
  { name: 'at', title: 'Asked', type: 'time', width: 210, value: ({ requestedAt }) => requestedAt },
  { name: 'what', title: 'What is asked', type: 'text', value: ({ kind }) => ASKED[kind].title },
  { name: 'number', title: 'Claim or payment', type: 'text', width: 190, value: ({ number, trace }) => number ?? trace },
  { name: 'payer', title: 'Payer', type: 'text', width: 220, value: ({ payerName }) => payerName },
  { name: 'by', title: 'By', type: 'text', width: 130, value: ({ requestedBy }) => requestedBy },
  { name: 'cents', title: 'Money', type: 'amount', value: ({ amountCents }) => amountCents },
  { name: 'state', title: 'State', type: 'state', width: 160, value: ({ state }) => state, states: APPROVAL_STATES },
]

const FILTERS: Filter[] = [
  { type: 'choice', name: 'state', label: 'State', without: APPROVAL_STATES.OPEN.word, options: (['APPROVED', 'REFUSED', 'STALE'] as const).map((value) => ({ value, label: APPROVAL_STATES[value].word })) },
]

function whyNot({ mine, mayDecide }: ApprovalRequest, isManager: boolean) {
  if (mine) return 'You asked for this. Somebody else has to decide.'
  if (!isManager) return 'A billing manager or a finance manager decides.'
  return mayDecide ? undefined : 'This is more than you can agree to. A finance manager can.'
}

function Detail({ asked }: { asked: ApprovalRequest }) {
  const { may } = useSession()
  const client = useQueryClient()
  const [decided, setDecided] = useState<ApprovalRequest>()
  const request = decided ?? asked
  const { id, kind, state, subjectId, remittanceId, trace, number, mine } = request
  const isManager = may('unpost.approve')
  const object = number ?? trace ?? ASKED[kind].title
  const reasonNot = whyNot(request, isManager)
  const isAboutException = kind === 'POST_BY_HAND' || kind === 'ACCEPT_TAKEBACK'

  async function keep(answer: ApprovalRequest) {
    setDecided(answer)
    await client.invalidateQueries({ queryKey: getListApprovalsQueryKey().slice(0, 1) })
  }

  return (
    <>
      <div aria-live="polite" className="cb-verdict">
        <StatusTag state={state} states={APPROVAL_STATES} />
      </div>
      <p>{state === 'STALE' ? 'It had changed since the question, so nothing was done. It can be asked again.' : ASKED[kind].meaning}</p>
      <dl className="cb-facts">
        <dt>Reason</dt>
        <dd dir="auto">{request.reason}</dd>
        <dt>{isAboutException ? 'Given up' : 'Money'}</dt>
        <dd>
          <Amount cents={request.amountCents} />
        </dd>
        <dt>Payment</dt>
        <dd>{remittanceId && may('remittance.read') ? <Link to={`/remits/${remittanceId}`}>{trace}</Link> : trace}</dd>
        {number ? (
          <>
            <dt>Claim in the file</dt>
            <dd>{isAboutException && may('posting.read') ? <Link to={`/posting/exceptions/${subjectId}`}>{number}</Link> : number}</dd>
          </>
        ) : null}
        <dt>Asked by</dt>
        <dd>{mine ? 'you' : request.requestedBy}</dd>
        <dt>Asked</dt>
        <dd>
          <When at={request.requestedAt} />
        </dd>
        {request.decidedAt ? (
          <>
            <dt>Decided</dt>
            <dd>
              <When at={request.decidedAt} />
            </dd>
          </>
        ) : null}
        {request.decisionNote ? (
          <>
            <dt>Note</dt>
            <dd dir="auto">{request.decisionNote}</dd>
          </>
        ) : null}
      </dl>
      {state === 'OPEN' ? (
        <>
          {reasonNot ? <p>{reasonNot}</p> : null}
          {isManager && !mine ? (
            <div className="cb-form-end">
              {reasonNot ? null : <ConfirmAction action="Agree" object={object} effect={ASKED[kind].effect} danger={false} onConfirm={async () => keep(await approveRequest(id, {}))} />}
              <ConfirmAction action="Refuse" object={object} effect="Nothing is booked. It can be asked again." askReason onConfirm={async (note) => keep(await refuseRequest(id, { note }))} />
            </div>
          ) : null}
        </>
      ) : null}
    </>
  )
}

export function ApprovalsPage() {
  const { read, change } = useAddress()
  const client = useClientOfPage()
  const state = read('state') as ApprovalState | null
  const list = useListApprovals<ApprovalPage, Error>({ practiceId: client.practice?.id ?? '', ...(state ? { state } : {}), ...client.cursor }, { query: { enabled: Boolean(client.practice) } })
  return (
    <>
      <PageHeader title="Approvals">
        <span>What one person asked for and a second person has to agree to.</span>
      </PageHeader>
      <ClientChoice
        id="approvals-client"
        client={client}
        onChange={() => {
          change({ open: undefined })
        }}
      />
      <DataTable
        name="approvals"
        label="Approvals"
        answer={{ ...list, data: list.data?.items }}
        columns={COLUMNS}
        filters={FILTERS}
        rowId={({ id }) => id}
        next={list.data?.next}
        empty={{ title: 'Nothing waits for a second person' }}
        detail={{ title: ({ kind }) => ASKED[kind].title, body: (request) => <Detail key={request.id} asked={request} /> }}
      />
    </>
  )
}
