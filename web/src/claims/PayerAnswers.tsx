import { useQueryClient } from '@tanstack/react-query'
import { useEffect } from 'react'
import { askClaimStatus, getGetClaimQueryKey, getListClaimAnswersQueryKey, useListClaimAnswers, type ClaimRow, type ClaimStatusInquiries, type ClaimStatusInquiry } from '../../target/generated/billing'
import { useSession } from '../session/session'
import { ActionButton, DataTable, type Column } from '../ui'
import { ASKED_BY, INQUIRY_STATES, whatThePayerSays } from './words'

const BETWEEN_READS = 3_000
const MOST_READS = 100
const AT_THE_PAYER = ['SUBMITTED', 'ACCEPTED_BY_CLEARINGHOUSE', 'ACCEPTED_BY_PAYER']

const ANSWERS: Column<ClaimStatusInquiry>[] = [
  { name: 'asked', title: 'Asked', type: 'time', width: 220, value: ({ requestedAt }) => requestedAt },
  { name: 'by', title: 'By', type: 'text', width: 130, value: ({ source }) => ASKED_BY[source] },
  { name: 'state', title: 'Answer', type: 'state', width: 190, value: ({ state }) => state, states: INQUIRY_STATES },
  { name: 'says', title: 'What it says', type: 'text', value: whatThePayerSays },
  { name: 'paid', title: 'Paid, by its word', type: 'amount', width: 160, value: ({ paidCents }) => paidCents },
  { name: 'on', title: 'As of', type: 'time', width: 140, value: ({ reportedOn }) => reportedOn },
]

const isOpen = ({ state }: ClaimStatusInquiry) => state === 'REQUESTED' || state === 'QUEUED'

export function PayerAnswers({ head: { id, state } }: { head: ClaimRow }) {
  const { may } = useSession()
  const queries = useQueryClient()
  const answers = useListClaimAnswers<ClaimStatusInquiries, Error>(id, {
    query: { refetchInterval: (query) => (!query.state.error && (query.state.data as ClaimStatusInquiries | undefined)?.items.some(isOpen) && query.state.dataUpdateCount < MOST_READS ? BETWEEN_READS : false) },
  })
  const items = answers.data?.items
  const waits = items?.some(isOpen) ?? false

  useEffect(() => {
    if (!waits) return
    return () => {
      void queries.invalidateQueries({ queryKey: getGetClaimQueryKey(id) })
    }
  }, [waits, queries, id])

  return (
    <section>
      <h2>What the payer says</h2>
      <p>The payer can be asked where this claim is. Its answer never changes the state of the claim or its money: only a file from the payer does that.</p>
      {may('claim.write') && AT_THE_PAYER.includes(state) ? (
        <ActionButton
          action="Ask the payer"
          running="Asking"
          disabled={waits}
          onAct={async () => {
            try {
              await askClaimStatus(id)
            } finally {
              await Promise.all([getListClaimAnswersQueryKey(id), getGetClaimQueryKey(id)].map((queryKey) => queries.invalidateQueries({ queryKey })))
            }
          }}
        />
      ) : null}
      <DataTable name="claim-answers" label="Answers of the payer" answer={{ ...answers, data: items }} columns={ANSWERS} rowId={(one) => one.id} empty={{ title: 'The payer was not asked yet' }} />
    </section>
  )
}
