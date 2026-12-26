import { useQueryClient } from '@tanstack/react-query'
import { closePeriod, getListPeriodsQueryKey, reopenPeriod, useListPeriods, type Period, type PeriodPage } from '../../target/generated/ledger'
import { asRead } from '../admin/fields'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { useSession } from '../session/session'
import { ConfirmAction, DataTable, PageHeader, useAddress, useMonth, type Column, type StateMap } from '../ui'

const STATES: StateMap = {
  RUNNING: { word: 'open, not over', tone: 'waiting' },
  OPEN: { word: 'open, can be closed', tone: 'attention' },
  CLOSED: { word: 'closed', tone: 'good' },
}

function columnsOf(month: (day: string) => string): Column<Period>[] {
  return [
    { name: 'month', title: 'Month', type: 'text', width: 180, value: (period) => month(period.month) },
    { name: 'state', title: 'State', type: 'state', width: 200, value: ({ state, mayClose }) => (state === 'OPEN' && !mayClose ? 'RUNNING' : state), states: STATES },
    { name: 'closed', title: 'Closed', type: 'time', value: ({ closedAt }) => closedAt },
    { name: 'reason', title: 'Opened again because', type: 'text', value: ({ reopenReason }) => reopenReason },
  ]
}

function Actions({ period, name }: { period: Period; name: string }) {
  const { may } = useSession()
  const client = useQueryClient()
  const lookAgain = () => client.invalidateQueries({ queryKey: getListPeriodsQueryKey().slice(0, 1) })
  if (!may('period.approve')) return <p>A finance manager closes a month and opens it again.</p>
  if (period.state === 'CLOSED') {
    return (
      <ConfirmAction
        action="Open again"
        object={name}
        effect="Entries can count for this month again. Numbers that were reported for it may change."
        askReason
        longest={200}
        onConfirm={async (reason) => {
          await reopenPeriod(period.id, { reason }, asRead(period.version))
          await lookAgain()
        }}
      />
    )
  }
  if (!period.mayClose) return <p>This month can be closed when it is over.</p>
  return (
    <ConfirmAction
      action="Close month"
      object={name}
      effect="What is booked for this month from now on counts for the first day of the next open month. The entry keeps the day it was meant for."
      onConfirm={async () => {
        await closePeriod(period.id, asRead(period.version))
        await lookAgain()
      }}
    />
  )
}

export function PeriodsPage() {
  const { change } = useAddress()
  const month = useMonth()
  const client = useClientOfPage()
  const list = useListPeriods<PeriodPage, Error>({ practiceId: client.practice?.id ?? '', ...client.cursor }, { query: { enabled: Boolean(client.practice) } })
  return (
    <>
      <PageHeader title="Months">
        <span>A closed month keeps its numbers. Choose a month to close it or to open it again.</span>
      </PageHeader>
      <ClientChoice
        id="months-client"
        client={client}
        onChange={() => {
          change({})
        }}
      />
      <DataTable
        name="months"
        label="Months"
        answer={{ ...list, data: list.data?.items }}
        columns={columnsOf(month)}
        rowId={({ id }) => id}
        next={list.data?.next}
        empty={{ title: 'Nothing is booked yet', next: <p>A month appears here with its first entry.</p> }}
        detail={{ title: (period) => month(period.month), body: (period) => <Actions period={period} name={month(period.month)} /> }}
      />
    </>
  )
}
