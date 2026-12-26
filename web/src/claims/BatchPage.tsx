import { useQueryClient } from '@tanstack/react-query'
import type { ReactNode } from 'react'
import { Link, useParams } from 'react-router'
import { getGetClaimBatchQueryKey, useGetClaimBatch, type ClaimBatch } from '../../target/generated/billing'
import { getGetOutboundBatchQueryKey, markBatchNotSent, sendBatchAgain, useGetOutboundBatch, type OutboundBatch } from '../../target/generated/edi'
import { isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ActionButton, ConfirmAction, PageHeader, StateView, StatusTag, When } from '../ui'
import { BATCH_MEANING, BATCH_STATES, whyHeld } from './words'

const BETWEEN_READS = 2_000
const MOST_READS = 150
const MOVING = ['QUEUED', 'UNKNOWN']

function Facts({ batch, file }: { batch: ClaimBatch; file: OutboundBatch | undefined }) {
  const { may } = useSession()
  const facts: [string, ReactNode][] = [
    ['Payer', batch.payerName],
    ['Claims', batch.claims],
    ['Still to leave', batch.queued || undefined],
    ['Sent', batch.submitted || undefined],
    ['Accepted', batch.accepted || undefined],
    ['Rejected', batch.rejected || undefined],
    ['Left out of the file', batch.omitted || undefined],
    ['Handed over', <When key="made" at={batch.createdAt} />],
    ['Taken by the clearinghouse', batch.sentAt ? <When at={batch.sentAt} /> : undefined],
    ['Readable for the clearinghouse', batch.readableAt ? <When at={batch.readableAt} /> : undefined],
    ['Last try', file?.lastSendingAt ? <When at={file.lastSendingAt} /> : undefined],
    ['File', file?.fileId && may('edi.file.read') ? <Link to={`/edi/files/${file.fileId}`}>Number {file.controlNumber}</Link> : file?.controlNumber],
  ]
  return (
    <dl className="cb-facts">
      {facts
        .filter(([, value]) => value !== undefined)
        .map(([name, value]) => (
          <div key={name} className="cb-fact">
            <dt>{name}</dt>
            <dd className="cb-figures">{value}</dd>
          </div>
        ))}
    </dl>
  )
}

function Decide({ file, changed }: { file: OutboundBatch; changed: () => Promise<unknown> }) {
  return (
    <section aria-label="What happens next">
      <h2>What happens next?</h2>
      {file.maySendAgain ? (
        <ActionButton
          action="Send again"
          running="Handing it over"
          onAct={async () => {
            await sendBatchAgain(file.id)
            await changed()
          }}
        />
      ) : null}
      {file.mayBeMarkedNotSent ? (
        <ConfirmAction
          action="Mark as not sent"
          object={file.controlNumber ? `file ${String(file.controlNumber)}` : 'this batch'}
          effect="The clearinghouse is asked once more. If it does not have the file, the claims come back and can leave in a new one."
          onConfirm={async () => {
            await markBatchNotSent(file.id)
            await changed()
          }}
        />
      ) : (
        <p className="cb-muted">The batch can be marked as not sent 10 minutes after the last try, because the file may still arrive.</p>
      )}
    </section>
  )
}

export function BatchPage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const queries = useQueryClient()
  const { data: batch, error, isPending, refetch } = useGetClaimBatch<ClaimBatch, Error>(id, {
    query: { refetchInterval: ({ state }) => (!state.error && state.data && MOVING.includes((state.data as ClaimBatch).state) && state.dataUpdateCount < MOST_READS ? BETWEEN_READS : false) },
  })
  const waits = batch !== undefined && MOVING.includes(batch.state)
  const { data: file } = useGetOutboundBatch<OutboundBatch, Error>(id, {
    query: { enabled: batch !== undefined, retry: false, refetchInterval: ({ state }) => ((waits || (state.data as OutboundBatch | undefined)?.state !== batch?.state) && state.dataUpdateCount + state.errorUpdateCount < MOST_READS ? BETWEEN_READS : false) },
  })
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the batch" />
  if (!batch) {
    return isMissing(error) ? <EntryNotFound what="batch" list="the claims" /> : <StateView kind="error" title="This batch could not be loaded" failure={error} onRetry={refetch} />
  }
  const code = batch.code ?? file?.code
  const isStuck = batch.state === 'HELD' || batch.state === 'REFUSED' || batch.state === 'UNKNOWN'
  return (
    <>
      <PageHeader title={`Batch to ${batch.payerName}`} />
      {error ? <StateView kind="error" title="This batch could not be read again" failure={error} onRetry={refetch} /> : null}
      <section>
        <div aria-live="polite" className="cb-verdict">
          <StatusTag state={batch.state} states={BATCH_STATES} />
        </div>
        <p>{BATCH_MEANING[batch.state]}</p>
        {code && batch.state !== 'SENT' ? <p>{whyHeld(code)}</p> : null}
        {batch.rejected > 0 ? (
          <p>
            <Link to="/claims?view=REJECTED">See the claims that were rejected</Link>
          </p>
        ) : null}
        {batch.omitted > 0 ? (
          <p>
            <Link to="/claims?view=TO_FIX">See the claims that were left out</Link>
          </p>
        ) : null}
        <Facts batch={batch} file={file} />
      </section>
      {isStuck && file && may('claim.write') ? (
        <Decide file={file} changed={() => Promise.all([getGetClaimBatchQueryKey(id), getGetOutboundBatchQueryKey(id)].map((queryKey) => queries.invalidateQueries({ queryKey })))} />
      ) : null}
    </>
  )
}
