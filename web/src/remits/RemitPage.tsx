import { useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { Link, useParams } from 'react-router'
import { useListPayers, type PayerPage } from '../../target/generated/billing'
import {
  assignRemittance,
  discardRemittance,
  getGetRemittanceQueryKey,
  releaseRemittance,
  useGetRemittance,
  useGetRemittanceTwin,
  useListRemittanceClaims,
  type Remittance,
  type RemittanceAdjustment,
  type RemittanceClaim,
  type RemittanceClaimPage,
  type RemittanceDetail,
  type RemittanceIssue,
  type RemittanceProviderAdjustment,
  type RemittanceTwin,
} from '../../target/generated/edi'
import { isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { Amount, ConfirmAction, DataTable, PageHeader, Select, StateView, StatusTag, useAddress, When, type Column } from '../ui'
import { Booked } from './Booked'
import { ADVICE, ISSUES, MEANING, PROVIDER_REASONS, REMIT_STATES } from './words'

const LOOK_AGAIN_MILLIS = 2_000
const MOVING = ['READING', 'CHECKED']

const ENTRIES: Column<RemittanceProviderAdjustment>[] = [
  { name: 'reason', title: 'Reason', type: 'text', value: ({ reason }) => PROVIDER_REASONS[reason] ?? reason },
  { name: 'reference', title: 'Number of the payer', type: 'text', width: 240, value: ({ reference }) => reference },
  { name: 'year', title: 'Year of the payer ends', type: 'time', width: 180, value: ({ fiscalPeriodEnd }) => fiscalPeriodEnd },
  { name: 'amount', title: 'Lowers the payment by', type: 'amount', width: 190, value: ({ amountCents }) => amountCents },
]

const CLAIMS: Column<RemittanceClaim>[] = [
  { name: 'pcn', title: 'Our number', type: 'text', width: 190, value: ({ pcn }) => pcn },
  { name: 'patient', title: 'Patient, as the file says', type: 'text', value: ({ patientName }) => patientName },
  { name: 'status', title: 'Code of the payer', type: 'text', width: 140, value: ({ status }) => status },
  { name: 'issue', title: 'What is wrong', type: 'text', width: 260, value: ({ issues }) => issues.map(({ code }) => ISSUES[code]).filter((issue, at, all) => all.indexOf(issue) === at).join(', ') },
  { name: 'charge', title: 'Charge', type: 'amount', value: ({ chargeCents }) => chargeCents },
  { name: 'patientPart', title: 'Patient owes', type: 'amount', value: ({ patientCents }) => patientCents },
  { name: 'paid', title: 'Paid', type: 'amount', value: ({ paidCents }) => paidCents },
]

function Sum({ remittance }: { remittance: Remittance }) {
  const { claimsCents, providerCents, totalCents } = remittance
  const right = claimsCents - providerCents
  return (
    <p className="cb-ledger-sum" aria-label="How it adds up" role="group">
      Claims <Amount cents={claimsCents} /> − provider level <Amount cents={providerCents} /> = {right === totalCents ? 'payment ' : ''}
      <Amount cents={right} />
      {right === totalCents ? null : (
        <>
          , but the payment says <Amount cents={totalCents} />
        </>
      )}
    </p>
  )
}

function Issue({ code, line, expectedCents, foundCents }: RemittanceIssue) {
  const isLimit = code.startsWith('TOO_MANY')
  const place = line === undefined ? ISSUES[code] : `Line ${String(line)}`
  if (expectedCents === undefined || foundCents === undefined) return <li>{place}</li>
  if (isLimit) return <li>{`${place}: ${String(foundCents)}, at most ${String(expectedCents)} are read`}</li>
  return (
    <li>
      {place}: the figures give <Amount cents={expectedCents} />, the file says <Amount cents={foundCents} />
    </li>
  )
}

function Adjustments({ adjustments }: { adjustments: RemittanceAdjustment[] }) {
  return adjustments.map(({ group, reason, amountCents }, at) => (
    <div key={at}>
      {group} {reason} <Amount cents={amountCents} />
    </div>
  ))
}

function ClaimDetail({ claim }: { claim: RemittanceClaim }) {
  return (
    <>
      {claim.held ? <p>This claim does not add up. It went on with a mark, and a person posts it by hand.</p> : null}
      {claim.issues.length > 0 ? (
        <ul>
          {claim.issues.map((issue, at) => (
            <Issue key={at} {...issue} />
          ))}
        </ul>
      ) : null}
      <dl className="cb-facts">
        <dt>Number of the payer</dt>
        <dd>{claim.payerClaimNumber ?? 'not given'}</dd>
        <dt>Paid</dt>
        <dd>
          <Amount cents={claim.paidCents} /> of <Amount cents={claim.chargeCents} />
        </dd>
        {claim.adjustments.length > 0 ? (
          <>
            <dt>For the whole claim</dt>
            <dd>
              <Adjustments adjustments={claim.adjustments} />
            </dd>
          </>
        ) : null}
        {claim.lines.map((line) => (
          <div key={line.lineNumber} className="cb-fact">
            <dt>
              Line {line.lineNumber}: {[line.code, ...line.modifiers].join(' ')}
            </dt>
            <dd>
              <Amount cents={line.paidCents} /> of <Amount cents={line.chargeCents} />
              <Adjustments adjustments={line.adjustments} />
              {line.remarks.length > 0 ? <div>Remarks {line.remarks.join(', ')}</div> : null}
            </dd>
          </div>
        ))}
      </dl>
    </>
  )
}

function Claims({ id, state }: { id: string; state: Remittance['state'] }) {
  const cursor = useAddress().read('cursor')
  const claims = useListRemittanceClaims<RemittanceClaimPage, Error>(id, cursor ? { cursor } : {}, { query: { enabled: state !== 'READING' } })
  if (state === 'READING') return null
  return (
    <section>
      <h2>Claims</h2>
      <DataTable
        name="remittance-claims"
        label="Claims"
        answer={{ ...claims, data: claims.data?.items }}
        next={claims.data?.next}
        columns={CLAIMS}
        rowId={({ position }) => String(position)}
        detail={{ title: ({ pcn }) => pcn, body: (claim) => <ClaimDetail claim={claim} /> }}
        empty={{ title: 'No claim in this payment' }}
      />
    </section>
  )
}

function Beside({ title, remittance }: { title: string; remittance: Remittance }) {
  return (
    <div>
      <h3>{title}</h3>
      <dl className="cb-facts">
        <dt>State</dt>
        <dd>
          <StatusTag state={remittance.state} states={REMIT_STATES} />
        </dd>
        <dt>Came</dt>
        <dd>
          <When at={remittance.receivedAt} />
        </dd>
        <dt>Payment date</dt>
        <dd>
          <When at={remittance.paymentDate} />
        </dd>
        <dt>Payment</dt>
        <dd>
          <Amount cents={remittance.totalCents} />
        </dd>
        <dt>Claims</dt>
        <dd className="cb-figures">{remittance.claimCount}</dd>
      </dl>
    </div>
  )
}

function Twin({ remittance }: { remittance: Remittance }) {
  const { data, error, isPending, refetch } = useGetRemittanceTwin<RemittanceTwin, Error>(remittance.id)
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the earlier payment" />
  if (!data) return <StateView kind="error" title="The earlier payment could not be loaded" failure={error} onRetry={refetch} />
  return (
    <section aria-label="Side by side">
      <h2>Is it the same payment?</h2>
      <p>{`Same claims: ${String(data.sameClaims)} of ${String(remittance.claimCount)}`}</p>
      <div className="cb-pair">
        <Beside title="The earlier one" remittance={data.remittance} />
        <Beside title="This one" remittance={remittance} />
      </div>
      <p>
        <Link to={`/remits/${data.remittance.id}`}>Open the earlier one</Link>
      </p>
    </section>
  )
}

function Choice({ label, options, onChange }: { label: string; options: { value: string; label: string }[]; onChange: (id: string) => void }) {
  const id = useId()
  return (
    <div className="cb-field">
      <label htmlFor={id}>{label}</label>
      <Select id={id} showSearch={{ optionFilterProp: 'label' }} options={options} onChange={onChange} />
    </div>
  )
}

function Owner({ remittance, changed }: { remittance: Remittance; changed: () => Promise<unknown> }) {
  const { me } = useSession()
  const [practiceId, setPractice] = useState<string>()
  const [payerId, setPayer] = useState<string>()
  const needsPayer = !remittance.payerId
  const payers = useListPayers<PayerPage, Error>({ limit: 100 }, { query: { enabled: needsPayer } })
  const isWhole = Boolean((remittance.practiceId ?? practiceId) && (remittance.payerId ?? payerId))
  return (
    <section>
      <h2>Whose payment is it?</h2>
      {remittance.practiceId ? null : <Choice label="Practice" options={me.practices.map(({ id, name }) => ({ value: id, label: name }))} onChange={setPractice} />}
      {needsPayer ? <Choice label="Payer" options={payers.data?.items.map(({ id, name }) => ({ value: id, label: name })) ?? []} onChange={setPayer} /> : null}
      {isWhole ? (
        <ConfirmAction
          action="Assign"
          object={remittance.trace}
          effect="The payment and all its claims belong to this practice and payer from now on. The checks run again, and it goes to the ledger when it adds up."
          askReason
          danger={false}
          onConfirm={async (reason) => {
            await assignRemittance(remittance.id, { ...(practiceId ? { practiceId } : {}), ...(payerId ? { payerId } : {}), reason })
            await changed()
          }}
        />
      ) : null}
    </section>
  )
}

function Decide({ remittance, changed }: { remittance: Remittance; changed: () => Promise<unknown> }) {
  const { may, me } = useSession()
  const { id, state, reason, trace } = remittance
  if (state !== 'HELD' && state !== 'DUPLICATE_SUSPECT') return null
  return (
    <>
      {state === 'HELD' && reason && ['PAYEE_UNKNOWN', 'PAYER_UNKNOWN'].includes(reason) && may('edi.partner.write') && me.allPractices ? <Owner remittance={remittance} changed={changed} /> : null}
      {may('remittance.write') ? (
        <section className="cb-form-end" aria-label="Decide">
          {state === 'DUPLICATE_SUSPECT' ? (
            <ConfirmAction
              action="It is a different payment"
              object={trace}
              effect="All its claims go to the ledger, beside those of the earlier payment. This cannot be undone."
              askReason
              onConfirm={async (why) => {
                await releaseRemittance(id, { reason: why })
                await changed()
              }}
            />
          ) : null}
          <ConfirmAction
            action="Discard"
            object={trace}
            effect="Nothing of this payment goes to the ledger, now or later. This cannot be undone."
            askReason
            onConfirm={async (why) => {
              await discardRemittance(id, { reason: why })
              await changed()
            }}
          />
        </section>
      ) : null}
    </>
  )
}

function Facts({ remittance }: { remittance: Remittance }) {
  const { may } = useSession()
  return (
    <dl className="cb-facts">
      <dt>Payer</dt>
      <dd>{[remittance.payerName, remittance.payerCode].filter(Boolean).join(', ')}</dd>
      <dt>Payee</dt>
      <dd>{[remittance.payeeName, remittance.payeeNpi].filter(Boolean).join(', ')}</dd>
      <dt>Payment date</dt>
      <dd>
        <When at={remittance.paymentDate} />
      </dd>
      <dt>Way of payment</dt>
      <dd>{remittance.method}</dd>
      <dt>Came</dt>
      <dd>
        <When at={remittance.receivedAt} />
      </dd>
      {may('edi.file.read') ? (
        <>
          <dt>File</dt>
          <dd>
            <Link to={`/edi/files/${remittance.fileId}`}>The file with its text</Link>
          </dd>
        </>
      ) : null}
    </dl>
  )
}

export function RemitPage() {
  const { id = '' } = useParams()
  const client = useQueryClient()
  const { may } = useSession()
  const { data, error, isPending, refetch } = useGetRemittance<RemittanceDetail, Error>(id, {
    query: { refetchInterval: ({ state }) => (state.data && MOVING.includes((state.data as RemittanceDetail).remittance.state) ? LOOK_AGAIN_MILLIS : false) },
  })
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the payment" />
  if (!data) {
    return isMissing(error) ? <EntryNotFound what="payment" list="the payments of payers" /> : <StateView kind="error" title="This payment could not be loaded" failure={error} onRetry={refetch} />
  }
  const { remittance, providerAdjustments } = data
  const { state } = remittance
  const issues = data.issues.filter(({ code }) => (code !== 'PAYEE_UNKNOWN' || !remittance.practiceId) && (code !== 'PAYER_UNKNOWN' || !remittance.payerId))
  return (
    <>
      <PageHeader title={`Payment ${remittance.trace}`} />
      <section>
        <div aria-live="polite" className="cb-verdict">
          <StatusTag state={state} states={REMIT_STATES} />
        </div>
        <p>{MEANING[state]}</p>
        {state === 'READING' ? null : <Sum remittance={remittance} />}
        {state !== 'READING' && remittance.heldCount > 0 ? <p>{remittance.heldCount === 1 ? '1 claim does not add up by itself.' : `${String(remittance.heldCount)} claims do not add up by themselves.`}</p> : null}
        {issues.map(({ code }) => (
          <p key={code}>
            <strong>{ISSUES[code]}.</strong> {ADVICE[code]}
          </p>
        ))}
      </section>
      {state === 'DUPLICATE_SUSPECT' ? <Twin remittance={remittance} /> : null}
      <Decide remittance={remittance} changed={() => client.invalidateQueries({ queryKey: getGetRemittanceQueryKey(id) })} />
      <Facts remittance={remittance} />
      {state === 'RELEASED' && may('posting.read') ? <Booked id={id} /> : null}
      {providerAdjustments.length > 0 ? (
        <section>
          <h2>Provider level entries</h2>
          <DataTable
            name="provider-entries"
            label="Provider level entries"
            answer={{ data: providerAdjustments, error: null, isPending: false, dataUpdatedAt: 0, refetch }}
            columns={ENTRIES}
            rowId={(entry) => entry.id}
            empty={{ title: 'No entry' }}
          />
        </section>
      ) : null}
      <Claims id={id} state={state} />
    </>
  )
}
