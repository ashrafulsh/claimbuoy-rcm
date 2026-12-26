import { useListEntries, type EntryPage, type EntryRow, type LedgerAccount, type ListEntriesParams } from '../../target/generated/ledger'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { DataTable, PageHeader, useAddress, type Column, type Filter } from '../ui'
import { ACCOUNTS, KINDS } from './words'

const COLUMNS: Column<EntryRow>[] = [
  { name: 'day', title: 'Date', type: 'time', width: 140, value: ({ effectiveOn }) => effectiveOn, to: ({ id }) => `/ledger/entries/${id}` },
  { name: 'kind', title: 'What happened', type: 'text', value: ({ kind }) => KINDS[kind] },
  { name: 'sum', title: 'Each side', type: 'amount', value: ({ debitCents }) => debitCents },
  { name: 'asked', title: 'Moved from', type: 'time', width: 140, value: ({ originalDate }) => originalDate },
  { name: 'posted', title: 'Booked', type: 'time', value: ({ postedAt }) => postedAt },
]

const FILTERS: Filter[] = [
  { type: 'choice', name: 'account', label: 'Account', options: Object.entries(ACCOUNTS).map(([value, label]) => ({ value, label })) },
  { type: 'day', name: 'from', label: 'From' },
  { type: 'day', name: 'to', label: 'To' },
]

function wantedOf(read: (name: string) => string | null): Partial<ListEntriesParams> {
  const account = read('account')
  const from = read('from')
  const to = read('to')
  return { ...(account && account in ACCOUNTS ? { account: account as LedgerAccount } : {}), ...(from ? { from } : {}), ...(to ? { to } : {}) }
}

export function EntriesPage() {
  const { read, change } = useAddress()
  const client = useClientOfPage()
  const list = useListEntries<EntryPage, Error>({ practiceId: client.practice?.id ?? '', ...wantedOf(read), ...client.cursor }, { query: { enabled: Boolean(client.practice) } })
  return (
    <>
      <PageHeader title="Journal">
        <span>Every amount that was booked, with both its sides. An entry never changes, a mistake is taken back by a second one.</span>
      </PageHeader>
      <ClientChoice
        id="journal-client"
        client={client}
        onChange={() => {
          change({})
        }}
      />
      <DataTable
        name="journal"
        label="Entries"
        answer={{ ...list, data: list.data?.items }}
        columns={COLUMNS}
        rowId={({ id }) => id}
        next={list.data?.next}
        filters={FILTERS}
        empty={{ title: 'Nothing is booked yet' }}
      />
    </>
  )
}
