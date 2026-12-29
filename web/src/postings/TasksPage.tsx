import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { closeLedgerTask, getListLedgerTasksQueryKey, useListLedgerTasks, type LedgerTask, type LedgerTaskKind, type LedgerTaskPage, type LedgerTaskState } from '../../target/generated/ledger'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { useSession } from '../session/session'
import { ConfirmAction, DataTable, PageHeader, StatusTag, useAddress, When, type Column, type Filter } from '../ui'
import { TASK_STATES, TASKS } from './words'

const COLUMNS: Column<LedgerTask>[] = [
  { name: 'since', title: 'Since', type: 'time', width: 210, value: ({ createdAt }) => createdAt },
  { name: 'kind', title: 'What to look after', type: 'text', value: ({ kind }) => TASKS[kind].title },
  { name: 'number', title: 'Claim or payment', type: 'text', width: 190, value: ({ number }) => number },
  { name: 'payer', title: 'Payer', type: 'text', width: 220, value: ({ payerName }) => payerName },
  { name: 'due', title: 'Expected by', type: 'time', width: 150, value: ({ dueOn }) => dueOn },
  { name: 'state', title: 'State', type: 'state', width: 110, value: ({ state }) => state, states: TASK_STATES },
]

const FILTERS: Filter[] = [
  { type: 'choice', name: 'kind', label: 'Kind', options: Object.entries(TASKS).map(([value, { title }]) => ({ value, label: title })) },
  { type: 'choice', name: 'state', label: 'State', without: TASK_STATES.OPEN.word, options: [{ value: 'DONE', label: TASK_STATES.DONE.word }] },
]

function Detail({ task: listed }: { task: LedgerTask }) {
  const { may } = useSession()
  const client = useQueryClient()
  const [closed, setClosed] = useState<LedgerTask>()
  const task = closed ?? listed
  const { id, kind, number, claimId, remittanceId, note, state } = task
  const place = claimId && may('claim.read') ? `/claims/${claimId}?part=balance` : remittanceId && may('remittance.read') ? `/remits/${remittanceId}` : undefined
  const shown = number ?? 'Open it'
  return (
    <>
      <div aria-live="polite" className="cb-verdict">
        <StatusTag state={state} states={TASK_STATES} />
      </div>
      <p>{TASKS[kind].meaning}</p>
      <dl className="cb-facts">
        <dt>{claimId ? 'Claim' : 'Number'}</dt>
        <dd>{place ? <Link to={place}>{shown}</Link> : shown}</dd>
        <dt>Payer</dt>
        <dd>{task.payerName ?? 'not given'}</dd>
        <dt>Since</dt>
        <dd>
          <When at={task.createdAt} />
        </dd>
        {note ? (
          <>
            <dt>Note</dt>
            <dd dir="auto">{note}</dd>
          </>
        ) : null}
      </dl>
      {state === 'OPEN' && may('posting.write') ? (
        <ConfirmAction
          action="Close task"
          object={TASKS[kind].title}
          effect="It leaves the list. No money moves."
          askReason
          danger={false}
          onConfirm={async (text) => {
            setClosed(await closeLedgerTask(id, { note: text }))
            await client.invalidateQueries({ queryKey: getListLedgerTasksQueryKey().slice(0, 1) })
          }}
        />
      ) : null}
    </>
  )
}

export function TasksPage() {
  const { read, change } = useAddress()
  const client = useClientOfPage()
  const kind = read('kind') as LedgerTaskKind | null
  const state = read('state') as LedgerTaskState | null
  const list = useListLedgerTasks<LedgerTaskPage, Error>(
    { practiceId: client.practice?.id ?? '', ...(kind ? { kind } : {}), ...(state ? { state } : {}), ...client.cursor },
    { query: { enabled: Boolean(client.practice) } },
  )
  return (
    <>
      <PageHeader title="Tasks about money">
        <span>What payers did that somebody has to look after. A task closes by itself when its cause is gone.</span>
      </PageHeader>
      <ClientChoice
        id="tasks-client"
        client={client}
        onChange={() => {
          change({ open: undefined })
        }}
      />
      <DataTable
        name="ledger-tasks"
        label="Tasks"
        answer={{ ...list, data: list.data?.items }}
        columns={COLUMNS}
        filters={FILTERS}
        rowId={({ id }) => id}
        next={list.data?.next}
        empty={{ title: 'No task is open' }}
        detail={{ title: (task) => TASKS[task.kind].title, body: (task) => <Detail key={task.id} task={task} /> }}
      />
    </>
  )
}
