import { useListBalances, useListEntries, type BalancePage, type EntryPage, type EntryRow, type LedgerAccount } from '../../target/generated/ledger'
import { Amount, LedgerTable, StateView, type Column } from '../ui'
import { KINDS } from './words'

const MOST = 100

const COLUMNS: Column<EntryRow>[] = [
  { name: 'day', title: 'Date', type: 'time', width: 140, value: ({ effectiveOn }) => effectiveOn },
  { name: 'kind', title: 'What happened', type: 'text', value: ({ kind }) => KINDS[kind], to: ({ id }) => `/ledger/entries/${id}` },
]

interface VisitProps {
  practiceId: string
  encounterId: string
}

function Owed({ practiceId, encounterId, account, patient }: VisitProps & { account: LedgerAccount; patient?: string }) {
  const { data, error, refetch } = useListBalances<BalancePage, Error>({ practiceId, encounterId, account, limit: MOST })
  if (error && !data) return <StateView kind="error" title="What is open could not be loaded" failure={error} onRetry={refetch} />
  const owed = new Map<string, number>()
  for (const { payerName, cents } of data?.items ?? []) {
    const name = patient ?? payerName ?? 'A payer without a name'
    owed.set(name, (owed.get(name) ?? 0) + cents)
  }
  return [...owed].map(([name, cents]) => (
    <div key={name} className="cb-fact">
      <dt>{name}</dt>
      <dd>
        <Amount cents={cents} />
      </dd>
    </div>
  ))
}

export function VisitBalance({ practiceId, encounterId }: VisitProps) {
  const list = useListEntries<EntryPage, Error>({ practiceId, encounterId, limit: MOST })
  const moved = list.data?.items.filter(({ receivableCents }) => receivableCents !== 0).reverse()
  return (
    <section aria-label="Balance">
      <dl className="cb-facts">
        <Owed practiceId={practiceId} encounterId={encounterId} account="AR_INSURANCE" />
        <Owed practiceId={practiceId} encounterId={encounterId} account="AR_PATIENT" patient="The patient" />
      </dl>
      {list.data?.next ? <p>Only the latest {MOST} entries are shown, so there is no running balance.</p> : null}
      <LedgerTable<EntryRow>
        name="visit-balance"
        label="Balance of the visit"
        answer={{ ...list, data: moved }}
        columns={COLUMNS}
        rowId={({ id }) => id}
        cents={({ receivableCents }) => receivableCents}
        sum={list.data?.next ? undefined : 'Open now'}
        running={!list.data?.next}
        empty={{ title: 'Nothing is booked for this visit' }}
      />
    </section>
  )
}
