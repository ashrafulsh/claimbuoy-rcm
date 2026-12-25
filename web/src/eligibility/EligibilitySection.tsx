import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import {
  applyEligibility,
  checkEligibility,
  getListEligibilityChecksQueryKey,
  planVisit,
  useGetEligibilityCheck,
  useGetEligibilityWords,
  useListEligibilityChecks,
  type Coverage,
  type EligibilityBenefit,
  type EligibilityCheck,
  type EligibilityCheckPage,
  type EligibilityWords,
  type NewPlannedVisit,
} from '../../target/generated/billing'
import { filled } from '../admin/fields'
import { useSession } from '../session/session'
import { ActionButton, Amount, DataTable, DayInput, FormField, FormPage, StateView, StatusTag, useAddress, When, type Column } from '../ui'
import { benefitText, CHECK_STATES, isOpen, meaningOf, shareText, suggestedEnd } from './words'

const BETWEEN_READS = 5_000
const MOST_READS = 24

const HISTORY: Column<EligibilityCheck>[] = [
  { name: 'at', title: 'Asked', type: 'time', width: 210, value: ({ requestedAt }) => requestedAt },
  { name: 'day', title: 'For the day', type: 'time', width: 130, value: ({ onDate }) => onDate },
  { name: 'state', title: 'Answer', type: 'state', width: 170, value: ({ state }) => state, states: CHECK_STATES },
  { name: 'copay', title: 'Copayment', type: 'amount', value: ({ copayCents }) => copayCents },
  { name: 'left', title: 'Deductible left', type: 'amount', width: 140, value: ({ deductibleLeftCents }) => deductibleLeftCents },
  { name: 'by', title: 'Asked by', type: 'text', width: 130, value: ({ source }) => (source === 'BATCH' ? 'Every night' : 'A person') },
]

const BENEFITS: Column<EligibilityBenefit & { place: number }>[] = [
  { name: 'code', title: 'Codes of the payer', type: 'text', width: 260, value: benefitText },
  { name: 'cents', title: 'Amount', type: 'amount', value: ({ cents }) => cents },
  { name: 'share', title: 'Share', type: 'text', width: 90, value: ({ share }) => (share === undefined ? undefined : shareText(share)) },
]

function Facts({ copayCents, coinsurance, deductibleTotalCents, deductibleLeftCents, endedOn }: EligibilityCheck) {
  const facts = [
    ['Copayment', copayCents === undefined ? undefined : <Amount key="copay" cents={copayCents} />],
    ['Share of the patient', coinsurance === undefined ? undefined : shareText(coinsurance)],
    [
      'Deductible left',
      deductibleLeftCents === undefined ? undefined : (
        <span key="left">
          <Amount cents={deductibleLeftCents} />
          {deductibleTotalCents === undefined ? null : (
            <>
              {' '}
              of <Amount cents={deductibleTotalCents} />
            </>
          )}
        </span>
      ),
    ],
    ['Last day of the coverage', endedOn ? <When key="end" at={endedOn} /> : undefined],
  ] as const
  const known = facts.filter(([, value]) => value !== undefined)
  if (known.length === 0) return null
  return (
    <dl className="cb-facts">
      {known.map(([name, value]) => (
        <div key={name} className="cb-fact">
          <dt>{name}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  )
}

function Words({ check }: { check: EligibilityCheck }) {
  const { data, error, isPending, refetch } = useGetEligibilityWords<EligibilityWords, Error>(check.id)
  if (isPending) return <StateView kind="loading" label="Loading the words of the payer" />
  if (error) return <StateView kind="error" title="The words of the payer could not be read" failure={error} onRetry={refetch} />
  return (
    <>
      {check.otherMember ? (
        <p>
          The payer knows this person under the member id <strong className="cb-figures">{data.memberId}</strong>.
        </p>
      ) : null}
      {data.texts.map((text, place) => (
        <p key={place} dir="auto">
          {text}
        </p>
      ))}
    </>
  )
}

function Suggestion({ check, coverage, changed }: { check: EligibilityCheck; coverage: Coverage; changed: () => void }) {
  const { may } = useSession()
  const end = suggestedEnd(check, coverage)
  if (isOpen(check) || (!end && !check.otherMember)) return null
  return (
    <div>
      <p>
        The answer differs from this record.
        {end ? (
          <>
            {' '}
            The payer ended the coverage on <When at={end} />.
          </>
        ) : null}
        {check.otherMember ? ' The payer uses another member id.' : null}
      </p>
      {may('coverage.write') ? (
        <ActionButton
          action="Apply to the coverage"
          running="Applying"
          onAct={async () => {
            await applyEligibility(check.id)
            changed()
          }}
        />
      ) : null}
    </div>
  )
}

function Answer({ first, coverage, changed, onAnswer }: { first: EligibilityCheck; coverage: Coverage; changed: () => void; onAnswer: () => void }) {
  const { data, error, refetch } = useGetEligibilityCheck<EligibilityCheck, Error>(first.id, {
    query: {
      enabled: isOpen(first),
      refetchInterval: ({ state }) => (!state.error && state.dataUpdateCount < MOST_READS && (!state.data || isOpen(state.data)) ? BETWEEN_READS : false),
    },
  })
  const check = data ?? first
  const answered = isOpen(first) && !isOpen(check)
  useEffect(() => {
    if (answered) onAnswer()
  }, [answered, onAnswer])
  const benefits = check.benefits.map((benefit, place) => ({ ...benefit, place }))
  return (
    <div>
      <div aria-live="polite" className="cb-verdict">
        <StatusTag state={check.state} states={CHECK_STATES} />
        <span className="cb-muted">
          for <When at={check.onDate} />, asked <When at={check.requestedAt} />
        </span>
      </div>
      <p>{meaningOf(check)}</p>
      {error ? <StateView kind="error" title="The check could not be read" failure={error} onRetry={refetch} /> : null}
      <Facts {...check} />
      {check.texts || check.otherMember ? <Words check={check} /> : null}
      <Suggestion check={check} coverage={coverage} changed={changed} />
      {benefits.length > 0 ? (
        <details>
          <summary>{benefits.length === 1 ? 'The one entry of the answer' : `All ${String(benefits.length)} entries of the answer`}</summary>
          <DataTable
            name="benefits"
            label="Entries of the answer"
            answer={{ data: benefits, error: null, isPending: false, dataUpdatedAt: 0, refetch: () => undefined }}
            columns={BENEFITS}
            rowId={({ place }) => String(place)}
            empty={{ title: 'The answer has no entries' }}
          />
        </details>
      ) : null}
    </div>
  )
}

function PlanVisit({ coverage }: { coverage: Coverage }) {
  return (
    <section>
      <h2>Plan a visit</h2>
      <p>The coverage of a planned visit is checked in the night before.</p>
      <FormPage<Pick<NewPlannedVisit, 'visitDate'>>
        submit="Plan visit"
        saved="Visit planned"
        refused="Not planned"
        onSave={({ visitDate }) => planVisit({ coverageId: coverage.head.id, visitDate })}
      >
        <FormField name="visitDate" label="Day of the visit" check={filled('Choose the day of the visit.')}>
          <DayInput />
        </FormField>
      </FormPage>
    </section>
  )
}

export function EligibilitySection({ coverage, changed }: { coverage: Coverage; changed: () => void }) {
  const { may } = useSession()
  const client = useQueryClient()
  const { read } = useAddress('checks')
  const cursor = read('cursor') ?? undefined
  const { id } = coverage.head
  const list = useListEligibilityChecks<EligibilityCheckPage, Error>(
    id,
    { limit: 10, ...(cursor ? { cursor } : {}) },
    {
      query: {
        refetchInterval: ({ state }) => (!state.error && state.dataUpdateCount < MOST_READS && state.data?.items.some(isOpen) ? BETWEEN_READS : false),
      },
    },
  )
  const [asked, setAsked] = useState<EligibilityCheck>()
  const [asking, setAsking] = useState(false)
  const newest = asked ?? (cursor ? undefined : list.data?.items[0])
  const isCurrent = newest?.coverageVersion === coverage.head.version
  const asks = may('eligibility.write') && coverage.status === 'ACTIVE'

  const [refresh] = useState(() => () => void client.invalidateQueries({ queryKey: getListEligibilityChecksQueryKey(id) }))

  return (
    <>
      <section>
        <h2>Eligibility</h2>
        {newest && !isCurrent ? <p>This coverage was changed after the last check. Check it again, the earlier answer is about the record as it was.</p> : null}
        {newest && isCurrent && !asking ? <Answer key={newest.id} first={newest} coverage={coverage} changed={changed} onAnswer={refresh} /> : null}
        {!newest && !list.isPending && !list.error ? <p>The payer was not asked about this coverage yet.</p> : null}
        {asks ? (
          <ActionButton
            action={newest ? 'Check again' : 'Check'}
            running="Asking the payer, for up to 20 seconds"
            disabled={list.isPending}
            onAct={async () => {
              setAsking(true)
              try {
                setAsked(await checkEligibility(id, newest ? { again: true } : {}))
              } finally {
                setAsking(false)
                refresh()
              }
            }}
          />
        ) : null}
        <DataTable
          name="eligibility-checks"
          prefix="checks"
          label="Earlier checks"
          answer={{ ...list, data: list.data?.items }}
          columns={HISTORY}
          rowId={(check) => check.id}
          next={list.data?.next}
          empty={{ title: 'No check yet' }}
        />
      </section>
      {asks ? <PlanVisit coverage={coverage} /> : null}
    </>
  )
}
