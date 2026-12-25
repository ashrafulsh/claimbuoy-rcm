import { useListFeeSchedules, type FeeSchedule, type FeeSchedulePage as Page } from '../../target/generated/billing'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, PageHeader, useAddress, type Column } from '../ui'
import { SET_STATES } from './CodeSetsPage'

export const shownStatus = ({ status, practiceId }: FeeSchedule) => (practiceId && status === 'CHECKED' ? 'ACTIVE' : status)

const COLUMNS: Column<FeeSchedule>[] = [
  { name: 'name', title: 'Fee schedule', type: 'text', value: ({ name }) => name, to: ({ id }) => `/setup/fee-schedules/${id}` },
  { name: 'version', title: 'Version', type: 'text', width: 110, value: ({ version }) => version },
  { name: 'payer', title: 'Of', type: 'text', value: ({ payerName, practiceName }) => payerName ?? practiceName },
  { name: 'first', title: 'From', type: 'time', width: 130, value: ({ firstDay }) => firstDay },
  { name: 'last', title: 'To', type: 'time', width: 130, value: ({ lastDay }) => lastDay },
  { name: 'rows', title: 'Fees', type: 'number', unit: '', width: 110, value: ({ rows }) => rows },
  { name: 'state', title: 'State', type: 'state', width: 190, value: shownStatus, states: SET_STATES },
]

export function FeeSchedulesPage() {
  const writes = useSession().may('feeschedule.write')
  const cursor = useAddress().read('cursor')
  const { data, error, isPending, dataUpdatedAt, refetch } = useListFeeSchedules<Page, Error>(cursor ? { cursor } : {})
  return (
    <>
      <PageHeader title="Fee schedules" action={writes ? <ButtonLink to="/setup/fee-schedules/new">Add fee schedule</ButtonLink> : undefined}>
        <span>The amounts a payer publishes, and the prices of each practice. A contract pays a percent of the first, a new charge begins with the second.</span>
      </PageHeader>
      <DataTable
        name="fee-schedules"
        label="Fee schedules"
        answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
        next={data?.next}
        columns={COLUMNS}
        rowId={({ id }) => id}
        empty={{ title: 'No fee schedule yet', next: writes ? <p>Add the fees of a payer, then write the contract that uses them.</p> : undefined }}
      />
    </>
  )
}
