import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useParams } from 'react-router'
import {
  getGetPostingExceptionQueryKey,
  getListPostingExceptionsQueryKey,
  solvePostingException,
  useGetPostingException,
  type ApprovalRequest,
  type FileClaim,
  type OwnClaim,
  type PostingException,
  type PostingExceptionDetail,
  type SolveRequest,
} from '../../target/generated/ledger'
import { isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { Amount, PageHeader, StateView, StatusTag, When } from '../ui'
import { SecondPerson } from './ClaimPostings'
import { Ways } from './Ways'
import { ASKED, REASONS, SOLUTIONS, STATES } from './words'

function Facts({ exception }: { exception: PostingException }) {
  const { may } = useSession()
  const { trace, remittanceId, payerName, paymentDate, cents, createdAt, retriedUntil, solution, solvedAt } = exception
  return (
    <dl className="cb-facts">
      <dt>Payment</dt>
      <dd>{may('remittance.read') ? <Link to={`/remits/${remittanceId}`}>{trace}</Link> : trace}</dd>
      <dt>Payer</dt>
      <dd>{payerName ?? 'not given'}</dd>
      <dt>Payment date</dt>
      <dd>
        <When at={paymentDate} />
      </dd>
      <dt>{exception.reason === 'PROVIDER_LEVEL' ? 'Lowers the payment by' : 'Paid for this claim'}</dt>
      <dd>
        <Amount cents={cents} />
      </dd>
      <dt>Waiting since</dt>
      <dd>
        <When at={createdAt} />
      </dd>
      {retriedUntil ? (
        <>
          <dt>Tried again by itself until</dt>
          <dd>
            <When at={retriedUntil} />, because the claim may still be on its way
          </dd>
        </>
      ) : null}
      {solution && solvedAt ? (
        <>
          <dt>{SOLUTIONS[solution]}</dt>
          <dd>
            <When at={solvedAt} />
          </dd>
        </>
      ) : null}
    </dl>
  )
}

function Theirs({ file }: { file: FileClaim }) {
  return (
    <div>
      <h3>What the payer sent</h3>
      <dl className="cb-facts">
        <dt>Number of the claim</dt>
        <dd>{file.pcn}</dd>
        <dt>Paid</dt>
        <dd>
          <Amount cents={file.paidCents} /> of <Amount cents={file.chargeCents} />
          {file.adjustments.map(({ group, reason, amountCents }, at) => (
            <div key={at}>
              {group} {reason} <Amount cents={amountCents} />
            </div>
          ))}
        </dd>
        {file.lines.map((line, place) => (
          <div key={place} className="cb-fact">
            <dt>
              Line {line.lineNumber}: {[line.code, ...line.modifiers].join(' ')}
            </dt>
            <dd>
              <Amount cents={line.paidCents} /> of <Amount cents={line.chargeCents} />
              {line.adjustments.map(({ group, reason, amountCents }, at) => (
                <div key={at}>
                  {group} {reason} <Amount cents={amountCents} />
                </div>
              ))}
            </dd>
          </div>
        ))}
      </dl>
    </div>
  )
}

function Ours({ claim, isOpen }: { claim: OwnClaim | undefined; isOpen: boolean }) {
  const { may } = useSession()
  return (
    <div>
      <h3>Our claim</h3>
      {claim ? (
        <dl className="cb-facts">
          <dt>Claim</dt>
          <dd>{may('claim.read') ? <Link to={`/claims/${claim.id}`}>Open the claim</Link> : 'found'}</dd>
          {claim.lines.map((line) => (
            <div key={line.id} className="cb-fact">
              <dt>
                Line {line.lineNo}: {[line.code, ...line.modifiers].join(' ')}
              </dt>
              <dd>
                <Amount cents={line.openCents} /> open of <Amount cents={line.chargeCents} />
                {isOpen && line.decided ? <div>Decided by an earlier payment</div> : null}
              </dd>
            </div>
          ))}
        </dl>
      ) : (
        <p>Not known yet.</p>
      )}
    </div>
  )
}

function Waits({ request }: { request: ApprovalRequest }) {
  return (
    <section aria-label="Waits for a second person">
      <h2>Waits for a second person</h2>
      <p>{ASKED[request.kind].meaning}</p>
      <dl className="cb-facts">
        <dt>Given up</dt>
        <dd>
          <Amount cents={request.amountCents} />
        </dd>
        <dt>Asked by</dt>
        <dd>{request.requestedBy}</dd>
        <dt>Reason</dt>
        <dd dir="auto">{request.reason}</dd>
      </dl>
      <SecondPerson />
    </section>
  )
}

export function ExceptionPage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const client = useQueryClient()
  const [stillOpen, setStillOpen] = useState(false)
  const { data, error, isPending, refetch } = useGetPostingException<PostingExceptionDetail, Error>(id)
  if (isPending) return <StateView kind="loading" shape="form" label="Loading what waits" />
  if (!data) {
    return isMissing(error) ? <EntryNotFound what="payment that waits" list="the payments that wait" /> : <StateView kind="error" title="This could not be loaded" failure={error} onRetry={refetch} />
  }
  const { exception, actions, file, claim, request } = data
  const reason = REASONS[exception.reason]
  const isOpen = exception.state === 'OPEN'

  async function solve(request: SolveRequest) {
    setStillOpen(false)
    const answer = await solvePostingException(id, request)
    client.setQueryData(getGetPostingExceptionQueryKey(id), answer)
    setStillOpen(answer.exception.state === 'OPEN' && !answer.request)
    void client.invalidateQueries({ queryKey: getListPostingExceptionsQueryKey().slice(0, 1) })
  }

  return (
    <>
      <PageHeader title={exception.number ? `${reason.title}: ${exception.number}` : reason.title} />
      <section>
        <div aria-live="polite" className="cb-verdict">
          <StatusTag state={exception.state} states={STATES} />
          {isOpen && stillOpen ? <p>It was tried and it still waits. The reason now is: {reason.title}.</p> : null}
        </div>
        {isOpen ? <p>{reason.meaning}</p> : null}
        {exception.codes.length > 0 ? (
          <p>
            <strong>{exception.codes.join(', ')}</strong>
            {isOpen && exception.reason === 'UNMAPPED_CODE' && may('reference.read') ? (
              <>
                {' '}
                <Link to="/setup/adjustment-roles">Open the adjustment reasons</Link>
              </>
            ) : null}
          </p>
        ) : null}
      </section>
      <Facts exception={exception} />
      {file ? (
        <section aria-label="Side by side">
          <h2>Side by side</h2>
          <div className="cb-pair">
            <Theirs file={file} />
            <Ours claim={claim} isOpen={isOpen} />
          </div>
        </section>
      ) : null}
      {request ? <Waits request={request} /> : null}
      {isOpen && !request && file && actions.length > 0 ? (
        may('posting.write') ? (
          <Ways key={`${exception.reason} ${claim?.id ?? ''}`} id={id} actions={actions} file={file} claim={claim} solve={solve} />
        ) : (
          <p>A person who posts payments can solve this.</p>
        )
      ) : null}
    </>
  )
}
