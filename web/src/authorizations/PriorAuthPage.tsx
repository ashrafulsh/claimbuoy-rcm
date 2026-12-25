import { useQueryClient } from '@tanstack/react-query'
import { useState, type ReactNode } from 'react'
import { Link, useParams } from 'react-router'
import {
  cancelPriorAuth,
  getGetPriorAuthQueryKey,
  sendPriorAuth,
  useGetPriorAuth,
  useGetPriorAuthWords,
  type PriorAuth,
  type PriorAuthAnswer,
  type PriorAuthDetail,
  type PriorAuthLine,
  type PriorAuthWords,
} from '../../target/generated/billing'
import { asRead, isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ActionButton, ConfirmAction, DataTable, PageHeader, StateView, StatusTag, When, type Column } from '../ui'
import { RecordAnswer } from './RecordAnswer'
import { AUTH_STATES, isOpen, mayAskAgain, meaningOf, ROUTES, shownState, URGENCIES } from './words'

const BETWEEN_READS = 5_000
const MOST_READS = 24

const LINES: Column<PriorAuthLine>[] = [
  { name: 'code', title: 'Code', type: 'text', width: 110, value: ({ code }) => code },
  { name: 'asked', title: 'Asked', type: 'number', unit: 'units', width: 120, value: ({ requestedUnits }) => requestedUnits },
  { name: 'wantedFrom', title: 'Asked from', type: 'time', width: 130, value: ({ wantedFrom }) => wantedFrom },
  { name: 'wantedTo', title: 'Asked to', type: 'time', width: 130, value: ({ wantedTo }) => wantedTo },
  { name: 'approved', title: 'Approved', type: 'number', unit: 'units', width: 120, value: ({ approvedUnits }) => approvedUnits },
  { name: 'used', title: 'Used', type: 'number', unit: 'units', width: 110, value: ({ usedUnits }) => usedUnits },
  { name: 'validFrom', title: 'Valid from', type: 'time', width: 130, value: ({ validFrom }) => validFrom },
  { name: 'validTo', title: 'Last day', type: 'time', width: 130, value: ({ validTo }) => validTo },
]

const ANSWERS: Column<PriorAuthAnswer & { place: number }>[] = [
  { name: 'at', title: 'Time', type: 'time', width: 210, value: ({ at }) => at },
  { name: 'state', title: 'Answer', type: 'state', width: 190, value: ({ state }) => state, states: AUTH_STATES },
  { name: 'number', title: 'Number', type: 'text', width: 180, value: ({ number }) => number },
  { name: 'reason', title: 'Reason code', type: 'text', width: 120, value: ({ reasonCode }) => reasonCode },
  { name: 'by', title: 'Written by', type: 'text', width: 120, value: ({ byPerson }) => (byPerson ? 'A person' : 'The payer') },
  { name: 'counted', title: 'Effect', type: 'text', width: 220, value: ({ counted }) => (counted ? 'Taken' : 'None, it was decided before') },
]

const asList = <Row,>(data: Row[]) => ({ data, error: null, isPending: false, dataUpdatedAt: 0, refetch: () => undefined })

function Words({ id }: { id: string }) {
  const { data, error, isPending, refetch } = useGetPriorAuthWords<PriorAuthWords, Error>(id)
  if (isPending) return <StateView kind="loading" label="Loading the words of the payer" />
  if (error) return <StateView kind="error" title="The words of the payer could not be read" failure={error} onRetry={refetch} />
  return data.texts.map((text, place) => (
    <p key={place} dir="auto">
      {text}
    </p>
  ))
}

function Facts({ request }: { request: PriorAuth }) {
  const { number, reasonCode, dueAt, sentAt, rounds, urgency, sentBy, providerName, payerName } = request
  const facts: [string, ReactNode][] = [
    ['Number of the payer', number],
    ['Reason code', reasonCode],
    ['Payer', payerName],
    ['Who gives the service', providerName],
    ['Urgency', URGENCIES[urgency]],
    ['Goes by', ROUTES[sentBy]],
    ['Sent', sentAt ? <When at={sentAt} /> : undefined],
    ['Asked again', rounds === 0 ? undefined : rounds === 1 ? 'once' : `${String(rounds)} times`],
    ['Answer due', dueAt ? <When at={dueAt} /> : undefined],
  ]
  return (
    <dl className="cb-facts">
      {facts
        .filter(([, value]) => value !== undefined)
        .map(([name, value]) => (
          <div key={name} className="cb-fact">
            <dt>{name}</dt>
            <dd>{value}</dd>
          </div>
        ))}
    </dl>
  )
}

function Steps({ request, changed, asked }: { request: PriorAuth; changed: () => Promise<unknown>; asked: () => void }) {
  const { id, state, sentBy, version, number } = request
  if (state === 'APPROVED' || state === 'PARTIAL') {
    return (
      <ConfirmAction
        action="Cancel authorization"
        object={number ?? ''}
        effect="It covers no service from here on. This does not tell the payer."
        onConfirm={async () => {
          await cancelPriorAuth(id, asRead(version))
          await changed()
        }}
      />
    )
  }
  if (state === 'DRAFT' ? sentBy === 'MANUAL' : !mayAskAgain(request)) return null
  return (
    <ActionButton
      action={state === 'DRAFT' ? 'Send' : 'Ask again now'}
      running="Handing it over"
      onAct={async () => {
        await sendPriorAuth(id)
        asked()
        await changed()
      }}
    />
  )
}

export function PriorAuthPage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const client = useQueryClient()
  const [asked, setAsked] = useState({ version: -1, reads: 0 })
  const { data, error, isPending, refetch } = useGetPriorAuth<PriorAuthDetail, Error>(id, {
    query: {
      refetchInterval: ({ state }) => {
        const request = state.data?.request
        const waits = request?.state === 'SENT' || (request?.state === 'PENDED' && request.version === asked.version)
        return !state.error && waits && state.dataUpdateCount < asked.reads + MOST_READS ? BETWEEN_READS : false
      },
    },
  })
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the request" />
  if (!data) {
    return isMissing(error) ? (
      <EntryNotFound what="request" list="the prior authorizations" />
    ) : (
      <StateView kind="error" title="This request could not be loaded" failure={error} onRetry={refetch} />
    )
  }
  const { request, answers } = data
  const writes = may('priorauth.write')
  const noteAsked = () => {
    setAsked({ version: request.version, reads: client.getQueryState(getGetPriorAuthQueryKey(id))?.dataUpdateCount ?? 0 })
  }
  const changed = () => client.invalidateQueries({ queryKey: getGetPriorAuthQueryKey(id) })
  return (
    <>
      <PageHeader title={`Prior authorization for ${request.patientNumber}`}>
        <p className="cb-facts-line">
          <Link to={`/patients/${request.patientId}`}>
            {request.firstName} {request.lastName}
          </Link>
          <span>
            Written on <When at={request.createdAt} />
          </span>
        </p>
      </PageHeader>
      {error ? <StateView kind="error" title="This request could not be read again" failure={error} onRetry={refetch} /> : null}
      <section>
        <div aria-live="polite" className="cb-verdict">
          <StatusTag state={shownState(request)} states={AUTH_STATES} />
        </div>
        <p>{meaningOf(request)}</p>
        {request.texts ? <Words key={request.version} id={id} /> : null}
        <Facts request={request} />
        {writes ? <Steps request={request} changed={changed} asked={noteAsked} /> : null}
      </section>
      <section>
        <h2>Services</h2>
        <DataTable name="auth-lines" label="Services" answer={asList(request.lines)} columns={LINES} rowId={({ code }) => code} empty={{ title: 'No service' }} />
      </section>
      {writes && (request.state === 'DRAFT' || isOpen(request)) ? (
        <RecordAnswer
          request={request}
          changed={changed}
          newer={async () => {
            const { data: read } = await refetch({ throwOnError: true })
            if (!read) throw new Error('This request could not be read.')
            return read.request
          }}
        />
      ) : null}
      <section>
        <h2>History</h2>
        <DataTable
          name="auth-answers"
          label="Answers"
          answer={asList(answers.map((answer, place) => ({ ...answer, place })))}
          columns={ANSWERS}
          rowId={({ place }) => String(place)}
          empty={{ title: 'No answer yet' }}
        />
      </section>
    </>
  )
}
