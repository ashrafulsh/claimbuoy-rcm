import type { ReactNode } from 'react'
import { Link, useParams } from 'react-router'
import { useGetEntry, type Entry, type EntryLine } from '../../target/generated/ledger'
import { isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ButtonLink, LedgerTable, PageHeader, StateView, When, type Column } from '../ui'
import { ACCOUNTS, KINDS } from './words'

type Placed = EntryLine & { place: number }

const COLUMNS: Column<Placed>[] = [
  { name: 'account', title: 'Account', type: 'text', width: 260, value: ({ account, code }) => `${String(code)} ${ACCOUNTS[account]}` },
  { name: 'payer', title: 'Payer', type: 'text', value: ({ payerName }) => payerName },
  { name: 'served', title: 'Date of service', type: 'time', width: 150, value: ({ serviceDate }) => serviceDate },
]

export function EntryPage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const { data: entry, error, isPending, refetch } = useGetEntry<Entry, Error>(id)
  if (isPending) return <StateView kind="loading" shape="rows" label="Loading the entry" />
  if (!entry) {
    return isMissing(error) ? <EntryNotFound what="entry" list="the journal" /> : <StateView kind="error" title="This entry could not be loaded" failure={error} onRetry={refetch} />
  }
  const { encounterId, reversesEntryId, reversedByEntryId } = entry
  const facts: [string, ReactNode][] = [
    ['Counts for', <When key="day" at={entry.effectiveOn} />],
    ...(entry.originalDate ? ([['Moved from', <When key="asked" at={entry.originalDate} />]] as [string, ReactNode][]) : []),
    ['Booked', <When key="posted" at={entry.postedAt} />],
    ...(entry.reason ? ([['Because', entry.reason]] as [string, ReactNode][]) : []),
  ]
  return (
    <>
      <PageHeader title={KINDS[entry.kind]} action={encounterId && may('encounter.read') ? <ButtonLink to={`/encounters/${encounterId}`}>Open visit</ButtonLink> : undefined}>
        {reversedByEntryId ? (
          <p>
            This entry was <Link to={`/ledger/entries/${reversedByEntryId}`}>taken back by a second one</Link>.
          </p>
        ) : null}
        {reversesEntryId ? (
          <p>
            This entry takes <Link to={`/ledger/entries/${reversesEntryId}`}>an earlier one</Link> back.
          </p>
        ) : null}
      </PageHeader>
      <dl className="cb-facts">
        {facts.map(([name, value]) => (
          <div key={name} className="cb-fact">
            <dt>{name}</dt>
            <dd dir="auto">{value}</dd>
          </div>
        ))}
      </dl>
      <LedgerTable<Placed>
        name="entry-lines"
        label="Lines"
        answer={{ data: entry.lines.map((line, place) => ({ ...line, place })), error: null, isPending: false, dataUpdatedAt: 0, refetch }}
        columns={COLUMNS}
        rowId={({ place }) => String(place)}
        cents={({ cents }) => cents}
        sum="Debit less credit"
        empty={{ title: 'No line' }}
      />
    </>
  )
}
