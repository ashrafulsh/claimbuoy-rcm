import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import {
  getListProviderAdjustmentsQueryKey,
  linkProviderAdjustment,
  reviewProviderAdjustment,
  useListProviderAdjustments,
  type ProviderAdjustment,
  type ProviderAdjustmentPage,
  type ProviderAdjustmentState,
} from '../../target/generated/ledger'
import { PROVIDER_REASONS } from '../remits/words'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { useSession } from '../session/session'
import { Amount, ConfirmAction, DataTable, FormField, FormPage, Input, PageHeader, StatusTag, useAddress, When, type Column, type Filter } from '../ui'
import { ENTRY_MEANING, ENTRY_STATES } from './words'

const LONGEST_NUMBER = 50
const nameOf = ({ reason }: ProviderAdjustment) => PROVIDER_REASONS[reason] ?? reason

const COLUMNS: Column<ProviderAdjustment>[] = [
  { name: 'day', title: 'Payment date', type: 'time', width: 150, value: ({ paymentDate }) => paymentDate },
  { name: 'reason', title: 'Reason', type: 'text', value: nameOf },
  { name: 'payer', title: 'Payer', type: 'text', width: 220, value: ({ payerName }) => payerName },
  { name: 'trace', title: 'Payment number', type: 'text', width: 180, value: ({ trace }) => trace },
  { name: 'state', title: 'State', type: 'state', width: 210, value: ({ state }) => state, states: ENTRY_STATES },
  { name: 'cents', title: 'Lowers the payment by', type: 'amount', width: 190, value: ({ cents }) => cents },
]

const FILTERS: Filter[] = [{ type: 'choice', name: 'state', label: 'State', options: Object.entries(ENTRY_STATES).map(([value, { word }]) => ({ value, label: word })) }]

function Detail({ entry: listed }: { entry: ProviderAdjustment }) {
  const { may } = useSession()
  const client = useQueryClient()
  const [changed, setChanged] = useState<ProviderAdjustment>()
  const entry = changed ?? listed
  const { id, state, trace, remittanceId, claimId, number, reference } = entry
  async function keep(answer: ProviderAdjustment) {
    setChanged(answer)
    await client.invalidateQueries({ queryKey: getListProviderAdjustmentsQueryKey().slice(0, 1) })
  }
  return (
    <>
      <div aria-live="polite" className="cb-verdict">
        <StatusTag state={state} states={ENTRY_STATES} />
      </div>
      <p>{ENTRY_MEANING[state]}</p>
      <dl className="cb-facts">
        <dt>Payment</dt>
        <dd>{may('remittance.read') ? <Link to={`/remits/${remittanceId}`}>{trace}</Link> : trace}</dd>
        <dt>Payment date</dt>
        <dd>
          <When at={entry.paymentDate} />
        </dd>
        <dt>Lowers the payment by</dt>
        <dd>
          <Amount cents={entry.cents} />
        </dd>
        <dt>Number of the payer</dt>
        <dd>{reference ?? 'not given'}</dd>
        {number ? (
          <>
            <dt>Claim</dt>
            <dd>{claimId && may('claim.read') ? <Link to={`/claims/${claimId}?part=balance`}>{number}</Link> : number}</dd>
          </>
        ) : null}
      </dl>
      {may('posting.write') && state === 'OPEN' ? (
        <FormPage<{ payerClaimNumber: string }>
          submit="Use this claim"
          saved=""
          refused="Not changed"
          onSave={async ({ payerClaimNumber }) => {
            await keep(await linkProviderAdjustment(id, { payerClaimNumber: payerClaimNumber.trim() }))
          }}
        >
          <FormField name="payerClaimNumber" label="Number of the payer for the claim" check={(value) => (typeof value === 'string' && value.trim() ? undefined : 'Write the number.')}>
            <Input autoComplete="off" spellCheck={false} maxLength={LONGEST_NUMBER} />
          </FormField>
        </FormPage>
      ) : null}
      {may('posting.write') && state === 'REVIEW' ? (
        <ConfirmAction
          action="I have looked at it"
          object={nameOf(entry)}
          effect="Its task closes. No money moves."
          askReason
          danger={false}
          onConfirm={async (note) => {
            await keep(await reviewProviderAdjustment(id, { note }))
          }}
        />
      ) : null}
    </>
  )
}

export function ProviderLevelPage() {
  const { read, change } = useAddress()
  const client = useClientOfPage()
  const state = read('state') as ProviderAdjustmentState | null
  const list = useListProviderAdjustments<ProviderAdjustmentPage, Error>(
    { practiceId: client.practice?.id ?? '', ...(state ? { state } : {}), ...client.cursor },
    { query: { enabled: Boolean(client.practice) } },
  )
  return (
    <>
      <PageHeader title="Provider level">
        <span>Amounts that changed a payment as a whole and belong to no claim: money taken back, carried on, interest.</span>
      </PageHeader>
      <ClientChoice
        id="provider-level-client"
        client={client}
        onChange={() => {
          change({ open: undefined })
        }}
      />
      <DataTable
        name="provider-level"
        label="Entries"
        answer={{ ...list, data: list.data?.items }}
        columns={COLUMNS}
        filters={FILTERS}
        rowId={({ id }) => id}
        next={list.data?.next}
        empty={{ title: 'No payer has changed a payment as a whole' }}
        detail={{ title: nameOf, body: (entry) => <Detail key={entry.id} entry={entry} /> }}
      />
    </>
  )
}
