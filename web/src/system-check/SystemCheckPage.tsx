import { Alert, Button, Empty, Flex, Skeleton, Table, Tag, Typography } from 'antd'
import { useState } from 'react'
import { RequestFailed } from '../api/request'
import { useGetSystemCheck, useStartSystemCheck, type SystemCheck, type TierResult } from '../../target/generated/billing'

const BETWEEN_READS = 500

const TIER_NAMES: Record<TierResult['tier'], string> = {
  POSTGRES: 'Postgres',
  KAFKA: 'Kafka',
  RABBIT: 'RabbitMQ and partner',
  REDIS: 'Redis',
  SEARCH: 'Search',
}

const STATES: Record<TierResult['state'], { color: string; text: string }> = {
  WAITING: { color: 'processing', text: 'waiting' },
  ANSWERED: { color: 'success', text: 'answered' },
  MISSING: { color: 'error', text: 'no answer' },
  OFF: { color: 'default', text: 'off in this profile' },
}

function Verdict({ check }: { check: SystemCheck }) {
  if (check.status === 'RUNNING') return <Alert type="info" showIcon title="Check is running" />
  if (check.status === 'PASSED') return <Alert type="success" showIcon title="Every part answered" />
  const silent = check.tiers.filter(({ state }) => state === 'MISSING').map(({ tier }) => TIER_NAMES[tier])
  return <Alert type="error" showIcon title={`No answer from ${silent.join(', ')}`} description="Waited 15 seconds." />
}

function Failure({ title, error }: { title: string; error: Error }) {
  const trace = error instanceof RequestFailed ? error.traceId : undefined
  return (
    <Alert
      type="error"
      showIcon
      title={title}
      description={
        <>
          {error.message}
          {trace ? <div>Trace id: {trace}</div> : null}
        </>
      }
    />
  )
}

function Result({ id }: { id: string }) {
  const { data, error, isPending } = useGetSystemCheck<SystemCheck, Error>(id, {
    query: { refetchInterval: ({ state }) => (!state.error && state.data?.status === 'RUNNING' ? BETWEEN_READS : false) },
  })
  if (isPending) {
    return (
      <div role="status" aria-label="Loading the check">
        <Skeleton active />
      </div>
    )
  }
  if (error) return <Failure title="The check could not be read" error={error} />
  return (
    <Flex vertical gap="middle">
      <div aria-live="polite">
        <Verdict check={data} />
      </div>
      <Table
        rowKey="tier"
        size="small"
        pagination={false}
        dataSource={data.tiers}
        columns={[
          { title: 'Part', dataIndex: 'tier', render: (tier: TierResult['tier']) => TIER_NAMES[tier] },
          {
            title: 'State',
            dataIndex: 'state',
            render: (state: TierResult['state']) => <Tag color={STATES[state].color}>{STATES[state].text}</Tag>,
          },
          {
            title: 'Time',
            dataIndex: 'milliseconds',
            align: 'right',
            render: (milliseconds?: number) => (milliseconds === undefined ? '' : `${String(milliseconds)} ms`),
          },
        ]}
      />
    </Flex>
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
    <Flex vertical gap="large">
      <Typography.Title level={1}>System check</Typography.Title>
      <Typography.Paragraph>Sends one message through every part of the system and shows which part answered.</Typography.Paragraph>
      <div>
        <Button
          type="primary"
          loading={isPending}
          onClick={() => {
            mutate()
          }}
        >
          Run check
        </Button>
      </div>
      {error ? <Failure title="The check did not start" error={error} /> : null}
      {id ? <Result id={id} /> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="No check has run yet" />}
    </Flex>
  )
}
