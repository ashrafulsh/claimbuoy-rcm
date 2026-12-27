import { useListPostingExceptions, type ExceptionGroup, type PostingException, type PostingExceptionPage, type PostingReason } from '../../target/generated/ledger'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { DataTable, PageHeader, useAddress, type Column, type Filter } from '../ui'
import { REASONS } from './words'

const GROUPS: Column<ExceptionGroup>[] = [
  { name: 'reason', title: 'Reason', type: 'text', value: ({ reason }) => REASONS[reason].title, to: ({ reason }) => `/posting/exceptions?reason=${reason}` },
  { name: 'count', title: 'Waiting', type: 'number', unit: '', value: ({ count }) => count },
  { name: 'cents', title: 'Money', type: 'amount', width: 160, value: ({ cents }) => cents },
  { name: 'oldest', title: 'The oldest since', type: 'time', value: ({ oldest }) => oldest },
]

const COLUMNS: Column<PostingException>[] = [
  { name: 'since', title: 'Waiting since', type: 'time', width: 210, value: ({ createdAt }) => createdAt, to: ({ id }) => `/posting/exceptions/${id}` },
  { name: 'reason', title: 'Reason', type: 'text', value: ({ reason, codes }) => [REASONS[reason].title, codes.join(', ')].filter(Boolean).join(': ') },
  { name: 'number', title: 'Number in the file', type: 'text', width: 180, value: ({ number }) => number },
  { name: 'payer', title: 'Payer', type: 'text', width: 220, value: ({ payerName }) => payerName },
  { name: 'trace', title: 'Payment number', type: 'text', width: 170, value: ({ trace }) => trace },
  { name: 'cents', title: 'Money', type: 'amount', value: ({ cents }) => cents },
]

const FILTERS: Filter[] = [{ type: 'choice', name: 'reason', label: 'Reason', options: Object.entries(REASONS).map(([value, { title }]) => ({ value, label: title })) }]

export function ExceptionsPage() {
  const { read, change } = useAddress()
  const client = useClientOfPage()
  const reason = read('reason') as PostingReason | null
  const list = useListPostingExceptions<PostingExceptionPage, Error>(
    { practiceId: client.practice?.id ?? '', ...(reason ? { reason } : {}), ...client.cursor },
    { query: { enabled: Boolean(client.practice) } },
  )
  const groups = list.data?.groups ?? []
  return (
    <>
      <PageHeader title="Payments that wait">
        <span>What a payer sent and nobody could book without a person. The money is in the ledger, without a place.</span>
      </PageHeader>
      <ClientChoice
        id="exceptions-client"
        client={client}
        onChange={() => {
          change({})
        }}
      />
      {groups.length > 0 ? (
        <section>
          <h2>By reason</h2>
          <DataTable name="exception-groups" prefix="groups" label="Reasons" answer={{ ...list, data: groups }} columns={GROUPS} rowId={(group) => group.reason} empty={{ title: 'Nothing waits' }} />
        </section>
      ) : null}
      <section>
        <h2>One by one, the oldest first</h2>
        <DataTable
          name="posting-exceptions"
          label="Payments that wait"
          answer={{ ...list, data: list.data?.items }}
          next={list.data?.next}
          columns={COLUMNS}
          filters={FILTERS}
          rowId={({ id }) => id}
          empty={{ title: 'Nothing waits', next: <p>Every claim that payers decided is booked.</p> }}
        />
      </section>
    </>
  )
}
