import { useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { Link } from 'react-router'
import {
  getListDepositsQueryKey,
  getListPostingsQueryKey,
  matchDeposit,
  unmatchDeposit,
  useListDepositCandidates,
  useListDeposits,
  useListPostings,
  type Deposit,
  type DepositCandidates,
  type DepositPage,
  type Posting,
  type PostingPage,
} from '../../target/generated/ledger'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { useSession } from '../session/session'
import { ActionButton, Amount, ButtonLink, ConfirmAction, DataTable, PageHeader, Segmented, Select, StateView, useAddress, When, type Column } from '../ui'
import { PROBLEMS } from './words'

const TABS = [
  { value: 'OPEN', label: 'Unknown' },
  { value: 'LATE', label: 'Late' },
  { value: 'MATCHED', label: 'Matched' },
] as const
const [FIRST] = TABS
const TOUCHED = [getListDepositsQueryKey, getListPostingsQueryKey].map((key) => key()[0])

const DAY: Column<Deposit> = { name: 'day', title: 'On the account', type: 'time', width: 150, value: ({ depositDate }) => depositDate }
const REFERENCE: Column<Deposit> = { name: 'reference', title: 'Number at the bank', type: 'text', width: 220, value: ({ reference }) => reference }
const MONEY: Column<Deposit> = { name: 'cents', title: 'Money', type: 'amount', width: 150, value: ({ cents }) => cents }
const OPEN: Column<Deposit>[] = [DAY, REFERENCE, { name: 'problem', title: 'Why it waits', type: 'text', value: ({ problem }) => problem && PROBLEMS[problem].title }, MONEY]
const MATCHED: Column<Deposit>[] = [
  DAY,
  REFERENCE,
  { name: 'payer', title: 'Payer', type: 'text', value: ({ posting }) => posting?.payerName },
  { name: 'paid', title: 'Payment date', type: 'time', width: 150, value: ({ posting }) => posting?.paymentDate },
  MONEY,
]

function lateColumns(mayOpen: boolean): Column<Posting>[] {
  return [
    { name: 'day', title: 'Payment date', type: 'time', width: 150, value: ({ paymentDate }) => paymentDate },
    { name: 'trace', title: 'Payment number', type: 'text', width: 220, value: ({ trace }) => trace, ...(mayOpen ? { to: ({ remittanceId }: Posting) => `/remits/${remittanceId}` } : {}) },
    { name: 'payer', title: 'Payer', type: 'text', value: ({ payerName }) => payerName },
    { name: 'cents', title: 'Money', type: 'amount', width: 150, value: ({ totalCents }) => totalCents },
  ]
}

function useLookAgain() {
  const client = useQueryClient()
  return () => client.invalidateQueries({ predicate: ({ queryKey: [address] }) => typeof address === 'string' && TOUCHED.some((start) => address.startsWith(start)) })
}

function Choose({ deposit }: { deposit: Deposit }) {
  const lookAgain = useLookAgain()
  const field = useId()
  const [chosen, setChosen] = useState<string>()
  const { data, error, isPending, refetch } = useListDepositCandidates<DepositCandidates, Error>(deposit.id)
  if (isPending) return <StateView kind="loading" shape="form" label="Loading payments of this amount" />
  if (!data) return <StateView kind="error" title="The payments could not be loaded" failure={error} onRetry={refetch} />
  if (data.items.length === 0) return <p>No booked payment of this amount is without a deposit.</p>
  return (
    <>
      <div className="cb-field">
        <label htmlFor={field}>Payment of the same amount</label>
        <Select
          id={field}
          value={chosen ?? null}
          options={data.items.map(({ remittanceId, trace, payerName, paymentDate }) => ({ value: remittanceId, label: [trace, payerName, paymentDate].filter(Boolean).join(', ') }))}
          onChange={setChosen}
        />
      </div>
      <ActionButton
        action="Use this payment"
        running="Booking"
        disabled={!chosen}
        onAct={async () => {
          if (chosen) await matchDeposit(deposit.id, { remittanceId: chosen })
          await lookAgain()
        }}
      />
    </>
  )
}

function Detail({ deposit }: { deposit: Deposit }) {
  const { may } = useSession()
  const lookAgain = useLookAgain()
  const { posting, problem } = deposit
  return (
    <>
      {problem ? <p>{PROBLEMS[problem].meaning}</p> : null}
      <dl className="cb-facts">
        <dt>On the account</dt>
        <dd>
          <When at={deposit.depositDate} />
        </dd>
        <dt>Money</dt>
        <dd>
          <Amount cents={deposit.cents} />
        </dd>
        {posting ? (
          <>
            <dt>Payment</dt>
            <dd>{may('remittance.read') ? <Link to={`/remits/${posting.remittanceId}`}>{posting.trace}</Link> : posting.trace}</dd>
          </>
        ) : null}
      </dl>
      {may('posting.write') && !posting ? <Choose deposit={deposit} /> : null}
      {may('posting.write') && posting ? (
        <ConfirmAction
          action="Unmatch"
          object={deposit.reference}
          effect="The deposit is taken back in the ledger with an opposite entry, and both sides wait again. This deposit is not matched by itself any more."
          askReason
          onConfirm={async (reason) => {
            await unmatchDeposit(deposit.id, { reason })
            await lookAgain()
          }}
        />
      ) : null}
    </>
  )
}

type Client = ReturnType<typeof useClientOfPage>

function Deposits({ state, client }: { state: 'OPEN' | 'MATCHED'; client: Client }) {
  const list = useListDeposits<DepositPage, Error>({ practiceId: client.practice?.id ?? '', state, ...client.cursor }, { query: { enabled: Boolean(client.practice) } })
  return (
    <DataTable
      name={`deposits-${state}`}
      label="Deposits"
      answer={{ ...list, data: list.data?.items }}
      columns={state === 'OPEN' ? OPEN : MATCHED}
      rowId={({ id }) => id}
      next={list.data?.next}
      empty={state === 'OPEN' ? { title: 'Every deposit has its payment' } : { title: 'No deposit has a payment yet' }}
      detail={{ title: ({ reference }) => reference, body: (deposit) => <Detail key={deposit.id} deposit={deposit} /> }}
    />
  )
}

function Late({ client }: { client: Client }) {
  const { may } = useSession()
  const list = useListPostings<PostingPage, Error>({ practiceId: client.practice?.id ?? '', late: true, ...client.cursor }, { query: { enabled: Boolean(client.practice) } })
  return (
    <>
      <p>Payments that are booked for 4 business days or longer, and no deposit is known.</p>
      <DataTable
        name="late-postings"
        label="Payments without a deposit"
        answer={{ ...list, data: list.data?.items }}
        columns={lateColumns(may('remittance.read'))}
        rowId={({ remittanceId }) => remittanceId}
        next={list.data?.next}
        empty={{ title: 'No deposit is late' }}
      />
    </>
  )
}

export function DepositsPage() {
  const { may } = useSession()
  const { read, change } = useAddress()
  const client = useClientOfPage()
  const { value: tab } = TABS.find(({ value }) => value === read('tab')) ?? FIRST
  return (
    <>
      <PageHeader title="Deposits" action={may('posting.write') ? <ButtonLink to="/posting/deposits/new">Add deposit</ButtonLink> : undefined}>
        <span>What the bank account received. A deposit finds its payment by number, amount and day.</span>
      </PageHeader>
      <ClientChoice
        id="deposits-client"
        client={client}
        onChange={() => {
          change({ open: undefined })
        }}
      />
      <Segmented
        aria-label="Which deposits"
        className="cb-tabs"
        value={tab}
        options={[...TABS]}
        onChange={(value) => {
          change({ tab: value === FIRST.value ? undefined : value, open: undefined })
        }}
      />
      {tab === 'LATE' ? <Late client={client} /> : <Deposits key={tab} state={tab} client={client} />}
    </>
  )
}
