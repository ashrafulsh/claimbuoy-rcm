import { useQueryClient } from '@tanstack/react-query'
import { Link, useParams } from 'react-router'
import {
  getGetFileQueryKey,
  releaseFile,
  useGetFile,
  type AnswerEntry,
  type EnvelopeEntry,
  type ExchangedFile,
  type FileDetail,
  type TransactionEntry,
} from '../../target/generated/edi'
import { isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ConfirmAction, IdText, PageHeader, StateView, StatusTag, When } from '../ui'
import { RawText } from './RawText'
import { ADVICE, ANSWERS, FILE_STATES, REASONS, SET_STATES, sizeOf, WAYS } from './words'

const LOOK_AGAIN_MILLIS = 3_000
const MOVING = ['RECEIVED', 'PROCESSING', 'PREPARED', 'UNKNOWN']
const CANNOT_BE_RELEASED = ['TOO_LARGE', 'TOO_MANY_PARTS', 'REFUSED_BY_PARTNER', 'WITHDRAWN']

function Held({ file, onRelease }: { file: ExchangedFile; onRelease: (reason: string) => Promise<unknown> }) {
  const { may } = useSession()
  if (file.state !== 'QUARANTINED' || !file.reason) return null
  return (
    <section>
      <h2>{REASONS[file.reason]}</h2>
      <p>{ADVICE[file.reason]}</p>
      {may('edi.partner.write') && !CANNOT_BE_RELEASED.includes(file.reason) ? (
        <ConfirmAction action="Release" object={file.name} effect="The file is read without the check that held it back. All other checks run again." askReason onConfirm={onRelease} />
      ) : null}
    </section>
  )
}

function Issues({ issues }: { issues: string[] }) {
  return issues.map((issue, at) => (
    <div key={at} dir="auto">
      {issue}
    </div>
  ))
}

function Envelopes({ envelopes, transactions }: { envelopes: EnvelopeEntry[]; transactions: TransactionEntry[] }) {
  return envelopes.map((envelope) => (
    <section key={envelope.id}>
      <h2>Envelope {envelope.controlNumber}</h2>
      <dl className="cb-facts">
        <dt>Sender</dt>
        <dd>{envelope.senderId}</dd>
        <dt>Receiver</dt>
        <dd>{envelope.receiverId}</dd>
        <dt>Day</dt>
        <dd>
          <When at={envelope.day} />
        </dd>
        {transactions
          .filter(({ envelopeId }) => envelopeId === envelope.id)
          .map(({ groupControl, setControl, type, state, issues }) => (
            <div key={`${String(groupControl)}-${setControl}`} className="cb-fact">
              <dt className="cb-figures">
                {type} no. {setControl}
              </dt>
              <dd>
                <StatusTag state={state} states={SET_STATES} />
                <Issues issues={issues} />
              </dd>
            </div>
          ))}
      </dl>
    </section>
  ))
}

function Answers({ answers }: { answers: AnswerEntry[] }) {
  if (answers.length === 0) return null
  return (
    <section>
      <h2>Answers in this file</h2>
      <dl className="cb-facts">
        {answers.map(({ kind, aboutControlNumber, aboutSetControl, aboutClaim, code, matched, issues }, at) => (
          <div key={at} className="cb-fact">
            <dt>{ANSWERS[kind]}</dt>
            <dd>
              About {aboutClaim ? `claim ${aboutClaim}` : `number ${String(aboutControlNumber)}`}
              {aboutSetControl ? `, transaction ${aboutSetControl}` : ''}: code {code}. {matched ? '' : 'We sent nothing with this number.'}
              <Issues issues={issues} />
            </dd>
          </div>
        ))}
      </dl>
    </section>
  )
}

function Facts({ file }: { file: ExchangedFile }) {
  return (
    <dl className="cb-facts">
      <dt>Partner</dt>
      <dd>
        <Link to={`/setup/partners/${file.partnerId}`}>{file.partnerName}</Link>
      </dd>
      <dt>{file.direction === 'IN' ? 'Came' : 'Written'}</dt>
      <dd>
        <When at={file.receivedAt} />
      </dd>
      {file.confirmedAt ? (
        <>
          <dt>Confirmed to the partner</dt>
          <dd>
            <When at={file.confirmedAt} />
          </dd>
        </>
      ) : null}
      {file.duplicateOf ? (
        <>
          <dt>Same as</dt>
          <dd>
            <Link to={`/edi/files/${file.duplicateOf}`}>the file that came first</Link>
          </dd>
        </>
      ) : null}
      {file.waived.length > 0 ? (
        <>
          <dt>Released in spite of</dt>
          <dd>{file.waived.map((reason) => REASONS[reason]).join(', ')}</dd>
        </>
      ) : null}
      <dt>Size</dt>
      <dd className="cb-figures">{sizeOf(file.bytes)}</dd>
      <dt>SHA-256</dt>
      <dd>
        <IdText id={file.sha256} />
      </dd>
    </dl>
  )
}

export function FilePage() {
  const { id = '' } = useParams()
  const client = useQueryClient()
  const { data, error, isPending, refetch } = useGetFile<FileDetail, Error>(id, {
    query: { refetchInterval: ({ state }) => (state.data && MOVING.includes((state.data as FileDetail).file.state) ? LOOK_AGAIN_MILLIS : false) },
  })
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the file" />
  if (!data) {
    return isMissing(error) ? <EntryNotFound what="file" list="the list of files" /> : <StateView kind="error" title="This file could not be loaded" failure={error} onRetry={refetch} />
  }
  const { file, envelopes, transactions, answers } = data
  return (
    <>
      <PageHeader title={file.name}>
        <p className="cb-facts-line">
          <StatusTag state={file.state} states={FILE_STATES} />
          <span>{WAYS[file.direction]}</span>
          {file.issueCount > 0 ? <span>{file.issueCount === 1 ? '1 fault' : `${String(file.issueCount)} faults`}</span> : null}
        </p>
      </PageHeader>
      <Held
        file={file}
        onRelease={async (reason) => {
          await releaseFile(id, { reason })
          await client.invalidateQueries({ queryKey: getGetFileQueryKey(id) })
        }}
      />
      <Facts file={file} />
      <Envelopes envelopes={envelopes} transactions={transactions} />
      <Answers answers={answers} />
      <RawText key={file.id} file={file} />
    </>
  )
}
