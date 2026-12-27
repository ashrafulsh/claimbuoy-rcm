import { useListPayers, type PayerPage } from '../../target/generated/billing'
import { useListRemittances, type Remittance, type RemittancePage, type RemittanceState } from '../../target/generated/edi'
import { useSession } from '../session/session'
import { DataTable, PageHeader, useAddress, type Column, type Filter } from '../ui'
import { ISSUES, REMIT_STATES } from './words'

const LOOK_AGAIN_MILLIS = 10_000
const MOST_PAYERS = 100
const AMOUNT = /^\d{1,13}([.]\d{1,2})?$/
const CENTS = 100

const COLUMNS: Column<Remittance>[] = [
  { name: 'at', title: 'Came', type: 'time', width: 190, value: ({ receivedAt }) => receivedAt },
  { name: 'trace', title: 'Payment number', type: 'text', width: 170, value: ({ trace }) => trace, to: ({ id }) => `/remits/${id}` },
  { name: 'payer', title: 'Payer', type: 'text', value: ({ payerName }) => payerName },
  { name: 'payment', title: 'Payment', type: 'amount', value: ({ totalCents }) => totalCents },
  { name: 'payee', title: 'Payee', type: 'text', width: 180, optional: true, value: ({ payeeName }) => payeeName },
  { name: 'state', title: 'State', type: 'state', width: 170, value: ({ state }) => state, states: REMIT_STATES },
  { name: 'reason', title: 'Reason', type: 'text', width: 180, value: ({ reason }) => (reason ? ISSUES[reason] : undefined) },
  { name: 'claims', title: 'Claims', type: 'number', unit: '', width: 80, value: ({ claimCount }) => claimCount },
  { name: 'held', title: 'Held claims', type: 'number', unit: '', width: 100, value: ({ heldCount }) => heldCount || undefined },
]

export function RemitsPage() {
  const { may } = useSession()
  const { read } = useAddress()
  const payers = useListPayers<PayerPage, Error>({ limit: MOST_PAYERS }, { query: { enabled: may('reference.read') } })
  const cursor = read('cursor')
  const state = read('state') as RemittanceState | null
  const payerId = read('payer')
  const trace = read('trace')?.trim()
  const amount = read('amount')?.trim().replace(/[$,]/g, '')
  const isAmount = !amount || AMOUNT.test(amount)
  const { data, error, isPending, dataUpdatedAt, refetch } = useListRemittances<RemittancePage, Error>(
    {
      ...(cursor ? { cursor } : {}),
      ...(state ? { state } : {}),
      ...(payerId ? { payerId } : {}),
      ...(trace ? { trace } : {}),
      ...(amount && isAmount ? { totalCents: Math.round(Number(amount) * CENTS) } : {}),
    },
    { query: { refetchInterval: LOOK_AGAIN_MILLIS } },
  )
  const filters: Filter[] = [
    { type: 'choice', name: 'state', label: 'State', options: Object.entries(REMIT_STATES).map(([value, { word }]) => ({ value, label: word })) },
    ...(may('reference.read') ? [{ type: 'choice' as const, name: 'payer', label: 'Payer', options: payers.data?.items.map(({ id, name }) => ({ value: id, label: name })) ?? [] }] : []),
    { type: 'search', name: 'trace', label: 'Payment number' },
    { type: 'search', name: 'amount', label: 'Payment' },
  ]
  return (
    <>
      <PageHeader title="Payments of payers">
        <span>Each remittance advice is checked before a claim of it reaches the ledger.</span>
      </PageHeader>
      {isAmount ? null : <p role="alert">Write an amount like 1234.50.</p>}
      <DataTable
        name="remittances"
        label="Payments"
        answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
        next={data?.next}
        columns={COLUMNS}
        filters={filters}
        rowId={({ id }) => id}
        empty={{ title: 'No payment yet', next: <p>Payments appear here as soon as a partner sends a remittance advice.</p> }}
      />
    </>
  )
}
