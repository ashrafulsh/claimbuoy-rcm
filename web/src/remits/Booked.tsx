import { useId } from 'react'
import { Link } from 'react-router'
import { useGetPosting, type Posting } from '../../target/generated/ledger'
import { isMissing } from '../admin/fields'
import { StateView, When } from '../ui'

const LOOK_AGAIN_MILLIS = 2_000
const MOVING = ['STAGING', 'POSTING']

export function Booked({ id }: { id: string }) {
  const name = useId()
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
  const { claimCount, posted, parked, totalCents, depositDate } = data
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
      {!depositDate && totalCents > 0 && !MOVING.includes(data.state) ? <p>No deposit is known yet.</p> : null}
    </section>
  )
}
