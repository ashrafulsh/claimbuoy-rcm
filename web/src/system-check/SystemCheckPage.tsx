import { useState } from 'react'
import { Button, DataTable, PageHeader, StateView, StatusTag, type Column, type StateMap } from '../ui'
import { useGetSystemCheck, useStartSystemCheck, type SystemCheck, type TierResult } from '../../target/generated/billing'

const BETWEEN_READS = 500

const TIER_NAMES: Record<TierResult['tier'], string> = {
  POSTGRES: 'Postgres',
  KAFKA: 'Kafka',
  RABBIT: 'RabbitMQ and partner',
  REDIS: 'Redis',
  SEARCH: 'Search',
}

const TIER_STATES: StateMap = {
  WAITING: { word: 'waiting', tone: 'waiting' },
  ANSWERED: { word: 'answered', tone: 'good' },
  MISSING: { word: 'no answer', tone: 'danger' },
  OFF: { word: 'off in this profile', tone: 'quiet' },
}

const COLUMNS: Column<TierResult>[] = [
  { name: 'part', title: 'Part', type: 'text', value: ({ tier }) => TIER_NAMES[tier] },
  { name: 'state', title: 'State', type: 'state', width: 180, value: ({ state }) => state, states: TIER_STATES },
  { name: 'time', title: 'Time', type: 'number', unit: 'ms', value: ({ milliseconds }) => milliseconds },
]

function verdicts(tiers: TierResult[]): StateMap {
  const silent = tiers.filter(({ state }) => state === 'MISSING').map(({ tier }) => TIER_NAMES[tier])
  return {
    RUNNING: { word: 'Check is running', tone: 'waiting' },
    PASSED: { word: 'Every part answered', tone: 'good' },
    FAILED: { word: `No answer from ${silent.join(', ')}`, tone: 'danger' },
  }
}

function Result({ id }: { id: string }) {
  const { data, error, isPending, dataUpdatedAt, refetch } = useGetSystemCheck<SystemCheck, Error>(id, {
    query: { refetchInterval: ({ state }) => (!state.error && state.data?.status === 'RUNNING' ? BETWEEN_READS : false) },
  })
  if (isPending) return <StateView kind="loading" shape="rows" label="Loading the check" />
  if (error) return <StateView kind="error" title="The check could not be read" failure={error} onRetry={refetch} />
  return (
    <div className="cb-narrow">
      <div aria-live="polite" className="cb-verdict">
        <StatusTag state={data.status} states={verdicts(data.tiers)} />
        {data.status === 'FAILED' ? <span className="cb-muted">Waited 15 seconds.</span> : null}
      </div>
      <DataTable
        name="system-check"
        label="Parts"
        answer={{ data: data.tiers, error: null, isPending: false, dataUpdatedAt, refetch }}
        columns={COLUMNS}
        rowId={({ tier }) => tier}
        empty={{ title: 'This check has no parts' }}
      />
    </div>
  )
}

export function SystemCheckPage() {
  const [id, setId] = useState<string>()
  const { mutate, isPending, error } = useStartSystemCheck<Error>({
    mutation: {
      onSuccess: (started) => {
        setId(started.id)
      },
    },
  })
  return (
    <>
      <PageHeader
        title="System check"
        action={
          <Button
            type="primary"
            loading={isPending}
            onClick={() => {
              mutate()
            }}
          >
            Run check
          </Button>
        }
      >
        <span>Sends one message through every part of the system and shows which part answered.</span>
      </PageHeader>
      {error ? <StateView kind="error" title="The check did not start" failure={error} /> : null}
      {id ? (
        <Result id={id} />
      ) : (
        <StateView kind="empty" title="No check has run yet">
          <p>A check takes a few seconds and changes no claim.</p>
        </StateView>
      )}
    </>
  )
}
