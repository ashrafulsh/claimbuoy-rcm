import { useQueries, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import type { DeadLetter, DeadLetterPage } from '../../target/generated/billing'
import { request } from '../api/request'
import { useSession } from '../session/session'
import { asFailure, Button, ConfirmAction, DataTable, Flex, IdText, PageHeader, StatusTag, useAddress, When, type Column, type Failure, type Filter, type StateMap } from '../ui'

type Letter = DeadLetter & { service: string }

const SERVICES: Record<string, string> = { billing: 'Billing', edi: 'Partner exchange', ledger: 'Ledger', insight: 'Reports' }
const STATES: StateMap = {
  PARKED: { word: 'open', tone: 'danger' },
  REPLAYED: { word: 'replayed', tone: 'good' },
  DISCARDED: { word: 'discarded', tone: 'quiet' },
}
const HAPPENED = { EVENT: 'A reader gave up on this event', JOB: 'A worker gave up on this job', UNSENT: 'This message never left' }
const LETTERS = 'dead-letters'
const LOOK_AGAIN_MILLIS = 5_000

const FILTERS: Filter[] = [
  { type: 'choice', name: 'service', label: 'Service', options: Object.entries(SERVICES).map(([value, label]) => ({ value, label })) },
  {
    type: 'choice',
    name: 'state',
    label: 'State',
    without: 'open',
    options: [
      { value: 'REPLAYED', label: 'replayed' },
      { value: 'DISCARDED', label: 'discarded' },
    ],
  },
]

const COLUMNS: Column<Letter>[] = [
  { name: 'at', title: 'Time', type: 'time', value: ({ at }) => at },
  { name: 'service', title: 'Service', type: 'text', width: 150, value: ({ service }) => SERVICES[service] },
  { name: 'type', title: 'Message', type: 'text', width: 190, value: ({ type }) => type },
  { name: 'source', title: 'Topic or queue', type: 'text', value: ({ source }) => source },
  { name: 'error', title: 'Reason', type: 'text', width: 240, value: ({ error }) => error },
  { name: 'attempts', title: 'Tries', type: 'number', unit: '', width: 80, value: ({ attempts }) => attempts },
  { name: 'state', title: 'State', type: 'state', width: 130, value: ({ state }) => state, states: STATES },
]

const pathOf = (service: string) => `/api/${service}/v1/platform/dead-letters`

function act({ service, id }: Letter, action: string, body?: object) {
  const content = body ? { headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) } : {}
  return request(`${pathOf(service)}/${encodeURIComponent(id)}/${action}`, { method: 'POST', ...content })
}

function Actions({ letter }: { letter: Letter }) {
  const client = useQueryClient()
  const { change } = useAddress()
  const [phase, setPhase] = useState<'open' | 'sending' | 'begun'>('open')
  const [failure, setFailure] = useState<Failure>()
  const lookAgain = () => client.invalidateQueries({ queryKey: [LETTERS] })

  async function replay() {
    setPhase('sending')
    setFailure(undefined)
    try {
      await act(letter, 'replay')
      setPhase('begun')
      void lookAgain()
    } catch (thrown) {
      setPhase('open')
      setFailure(asFailure(thrown))
    }
  }

  return (
    <>
      <Flex gap="small">
        <Button type="primary" loading={phase === 'sending'} onClick={() => void replay()}>
          Replay
        </Button>
        <ConfirmAction
          action="Discard"
          object={letter.type ?? letter.source}
          effect="The message is given up for good. What it should have changed stays as it is."
          askReason
          onConfirm={async (reason) => {
            await act(letter, 'discard', { reason })
            await lookAgain()
            change({ open: undefined }, { keepPlace: true, replace: true })
          }}
        />
      </Flex>
      <p role="status">{phase === 'begun' ? 'The replay has begun. The entry leaves the list when it worked; if it fails again, it stays with one more try.' : ''}</p>
      {failure ? (
        <p role="alert" className="cb-danger">
          {failure.message}
        </p>
      ) : null}
    </>
  )
}

function Details({ letter }: { letter: Letter }) {
  const { may } = useSession()
  return (
    <>
      <p>{HAPPENED[letter.kind]}.</p>
      <dl className="cb-facts">
        <dt>State</dt>
        <dd>
          <StatusTag state={letter.state} states={STATES} />
        </dd>
        <dt>Reason</dt>
        <dd>{letter.error ?? (letter.attempts === 0 ? 'Waits behind an earlier message of the same key' : 'Not known')}</dd>
        <dt>Tries</dt>
        <dd className="cb-figures">{letter.attempts}</dd>
        <dt>Topic or queue</dt>
        <dd>{letter.source}</dd>
        {letter.reader ? (
          <>
            <dt>Reader</dt>
            <dd>{letter.reader}</dd>
          </>
        ) : null}
        {letter.at ? (
          <>
            <dt>Time</dt>
            <dd>
              <When at={letter.at} />
            </dd>
          </>
        ) : null}
        {letter.messageId ? (
          <>
            <dt>Message id</dt>
            <dd>
              <IdText id={letter.messageId} />
            </dd>
          </>
        ) : null}
        {letter.tenantId ? (
          <>
            <dt>Company id</dt>
            <dd>
              <IdText id={letter.tenantId} />
            </dd>
          </>
        ) : null}
      </dl>
      {letter.state === 'PARKED' && may('platform.queue.write') ? <Actions key={letter.id} letter={letter} /> : null}
    </>
  )
}

const named = (services: string[]) => new Intl.ListFormat('en').format(services.map((service) => SERVICES[service] ?? service))

export function DeadLettersPage() {
  const { read } = useAddress()
  const chosen = read('service')
  const services = chosen !== null && chosen in SERVICES ? [chosen] : Object.keys(SERVICES)
  const alone = services.length === 1
  const asked = new URLSearchParams()
  for (const name of alone ? ['state', 'cursor'] : ['state']) {
    const value = read(name)
    if (value) asked.set(name, value)
  }
  const query = asked.size > 0 ? `?${asked.toString()}` : ''
  const answers = useQueries({
    queries: services.map((service) => ({
      queryKey: [LETTERS, service, query],
      queryFn: ({ signal }: { signal: AbortSignal }) => request<DeadLetterPage>(`${pathOf(service)}${query}`, { signal }),
      refetchInterval: LOOK_AGAIN_MILLIS,
    })),
  })
  const pages = answers.map(({ data }) => data)
  const letters = pages.flatMap((page, at) => (page?.items ?? []).map((letter): Letter => ({ ...letter, service: services[at] ?? '' })))
  if (!alone) letters.sort((one, other) => (other.at ?? '').localeCompare(one.at ?? ''))
  const silent = services.filter((_, at) => answers[at]?.error)
  const longer = services.filter((_, at) => pages[at]?.next)
  const noneAnswered = silent.length === services.length
  return (
    <>
      <PageHeader title="Dead letters">
        <span>Messages between the services that could not be handled. Repair the cause, then replay them.</span>
      </PageHeader>
      {silent.length > 0 && !noneAnswered ? (
        <p role="alert" className="cb-old">
          {named(silent)} {silent.length === 1 ? 'does' : 'do'} not answer, so messages may be missing here.
        </p>
      ) : null}
      <DataTable
        name="dead-letters"
        label="Dead letters"
        answer={{
          data: pages.some(Boolean) ? letters : undefined,
          error: noneAnswered ? (answers[0]?.error ?? null) : null,
          isPending: letters.length === 0 && answers.some(({ isPending }) => isPending),
          dataUpdatedAt: Math.min(...answers.map(({ dataUpdatedAt }) => dataUpdatedAt)),
          refetch: () => Promise.all(answers.map(({ refetch }) => refetch())),
        }}
        next={alone ? pages[0]?.next : undefined}
        columns={COLUMNS}
        rowId={({ service, id }) => `${service}:${id}`}
        filters={FILTERS}
        empty={{ title: 'Every message was handled' }}
        detail={{ title: ({ type, source }) => type ?? source, body: (letter) => <Details letter={letter} /> }}
      />
      {!alone && longer.length > 0 ? <p>{named(longer)} {longer.length === 1 ? 'has' : 'have'} more. Choose the service to see all of them.</p> : null}
    </>
  )
}
