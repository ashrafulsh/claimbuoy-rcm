import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { unpostClaim, useListClaimPostings, type ClaimPosting, type ClaimPostings as Postings } from '../../target/generated/ledger'
import { useSession } from '../session/session'
import { Amount, ConfirmAction, StateView, StatusTag, When } from '../ui'
import { POSTING_STATES, ROLES } from './words'

const STANDING = ['POSTED', 'NO_MONEY']

export function SecondPerson() {
  const { may } = useSession()
  return (
    <p role="status">
      Nothing is booked yet: a second person has to agree. {may('unpost.read') ? <Link to="/approvals">Open the approvals</Link> : null}
    </p>
  )
}

function Block({ posting, onUnpost }: { posting: ClaimPosting; onUnpost: (reason: string) => Promise<unknown> }) {
  const { may } = useSession()
  const { remittanceId, trace, role, state, exceptionId } = posting
  return (
    <div>
      <h3>{ROLES[role]}</h3>
      <dl className="cb-facts">
        <dt>State</dt>
        <dd>
          <StatusTag state={state} states={POSTING_STATES} />
          {exceptionId ? (
            <div>
              <Link to={`/posting/exceptions/${exceptionId}`}>See what is missing</Link>
            </div>
          ) : null}
        </dd>
        <dt>Payment</dt>
        <dd>{may('remittance.read') ? <Link to={`/remits/${remittanceId}`}>{trace}</Link> : trace}</dd>
        <dt>Payment date</dt>
        <dd>
          <When at={posting.paymentDate} />
        </dd>
        <dt>Paid</dt>
        <dd>
          <Amount cents={posting.paidCents} />
        </dd>
        {posting.adjustments.length > 0 ? (
          <>
            <dt>Not paid, and why</dt>
            <dd>
              {posting.adjustments.map(({ group, reason, amountCents }, at) => (
                <div key={at}>
                  {group} {reason} <Amount cents={amountCents} />
                </div>
              ))}
            </dd>
          </>
        ) : null}
      </dl>
      {STANDING.includes(state) && may('unpost.write') ? (
        <ConfirmAction
          action="Unpost"
          object={`${ROLES[role]}, ${trace}`}
          effect="What was booked is turned around with an opposite entry, and it waits to be posted right. The payment of the payer stays."
          askReason
          onConfirm={onUnpost}
        />
      ) : null}
    </div>
  )
}

export function ClaimPostings({ practiceId, claimId }: { practiceId: string; claimId: string }) {
  const client = useQueryClient()
  const [isAsked, setAsked] = useState(false)
  const { data, error, isPending, refetch } = useListClaimPostings<Postings, Error>({ practiceId, claimId })
  if (isPending) return <StateView kind="loading" shape="form" label="Loading what the payer decided" />
  if (!data) return <StateView kind="error" title="What the payer decided could not be loaded" failure={error} onRetry={refetch} />
  return (
    <section aria-label="What the payer decided">
      <h2>What the payer decided</h2>
      {data.items.length === 0 ? <p>No payer has decided about this claim yet.</p> : null}
      {isAsked ? <SecondPerson /> : null}
      <div className="cb-pair">
        {data.items.map((posting) => (
          <Block
            key={posting.id}
            posting={posting}
            onUnpost={async (reason) => {
              const request: unknown = await unpostClaim(posting.id, { reason })
              setAsked(Boolean(request))
              await client.invalidateQueries()
            }}
          />
        ))}
      </div>
    </section>
  )
}
