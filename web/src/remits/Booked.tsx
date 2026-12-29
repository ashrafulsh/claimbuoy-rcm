import { useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { Link } from 'react-router'
import { getGetPostingQueryKey, unpostFile, useGetPosting, type Posting } from '../../target/generated/ledger'
import { isMissing } from '../admin/fields'
import { SecondPerson } from '../postings/ClaimPostings'
import { useSession } from '../session/session'
import { ConfirmAction, StateView, When } from '../ui'

const LOOK_AGAIN_MILLIS = 2_000
const MOVING = ['STAGING', 'POSTING', 'UNPOSTING']
const LEAVING: Partial<Record<Posting['state'], string>> = {
  UNPOSTING: 'This payment is being taken out of the ledger.',
  UNPOSTED: 'This payment was taken out of the ledger. Nothing of it counts any more.',
}

export function Booked({ id }: { id: string }) {
  const name = useId()
  const { may } = useSession()
  const client = useQueryClient()
  const [isAsked, setAsked] = useState(false)
  const { data, error, isPending, refetch } = useGetPosting<Posting, Error>(id, {
    query: {
      refetchInterval: ({ state }) => {
        const isOnItsWay = state.data ? MOVING.includes((state.data as Posting).state) : state.error !== null && isMissing(state.error)
        return isOnItsWay ? LOOK_AGAIN_MILLIS : false
      },
    },
  })
  if (isPending) return <StateView kind="loading" shape="form" label="Loading what is booked" />
  if (!data) {
    return isMissing(error) ? <p>The ledger starts with it in a moment.</p> : <StateView kind="error" title="What is booked could not be loaded" failure={error} onRetry={refetch} />
  }
  const { claimCount, posted, parked, totalCents, depositDate, state, trace } = data
  if (LEAVING[state]) {
    return (
      <section aria-label="In the ledger">
        <h2>In the ledger</h2>
        <p>{LEAVING[state]}</p>
      </section>
    )
  }
  const isBooked = !MOVING.includes(state)
  return (
    <section aria-label="In the ledger">
      <h2>In the ledger</h2>
      {claimCount > 0 ? (
        <div className="cb-field">
          <label htmlFor={name}>{`${String(posted)} of ${String(claimCount)} claims booked`}</label>
          <progress id={name} className="cb-progress" max={claimCount} value={posted} />
        </div>
      ) : null}
      {parked > 0 ? (
        <p>
          <Link to="/posting/exceptions">{parked === 1 ? '1 claim waits for a person' : `${String(parked)} claims wait for a person`}</Link>
        </p>
      ) : null}
      {depositDate ? (
        <p>
          The deposit is on the bank account since <When at={depositDate} />.
        </p>
      ) : null}
      {!depositDate && totalCents > 0 && isBooked ? <p>No deposit is known yet.</p> : null}
      {isAsked ? <SecondPerson /> : null}
      {isBooked && !isAsked && may('unpost.write') ? (
        <ConfirmAction
          action="Unpost the payment"
          object={trace}
          effect="For a payment that should not be there. Everything that was booked for it is turned around, for all its claims, once a second person agrees."
          askReason
          onConfirm={async (reason) => {
            await unpostFile(id, { reason })
            setAsked(true)
            await client.invalidateQueries({ queryKey: getGetPostingQueryKey(id) })
          }}
        />
      ) : null}
    </section>
  )
}
