import { useQueryClient } from '@tanstack/react-query'
import { useParams } from 'react-router'
import { getGetFeeScheduleQueryKey, getListFeeSchedulesQueryKey, loadFeeSchedule, useGetFeeSchedule, type FeeSchedule } from '../../target/generated/billing'
import { isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { PageHeader, StateView, StatusTag, When } from '../ui'
import { SET_STATES } from './CodeSetsPage'
import { shownStatus } from './FeeSchedulesPage'
import { BadRows, FileStep } from './FileStep'

export function FeeSchedulePage() {
  const { id = '' } = useParams()
  const writes = useSession().may('feeschedule.write')
  const client = useQueryClient()
  const { data: schedule, error, isPending, refetch } = useGetFeeSchedule<FeeSchedule, Error>(id)
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the fee schedule" />
  if (!schedule) {
    return isMissing(error) ? (
      <EntryNotFound what="fee schedule" list="the fee schedules" />
    ) : (
      <StateView kind="error" title="This fee schedule could not be loaded" failure={error} onRetry={refetch} />
    )
  }
  return (
    <>
      <PageHeader title={schedule.name}>
        <p className="cb-facts-line">
          <StatusTag state={shownStatus(schedule)} states={SET_STATES} />
          <span>{schedule.payerName ?? schedule.practiceName}</span>
          <span>Version {schedule.version}</span>
        </p>
      </PageHeader>
      <dl className="cb-facts">
        <dt>Dates of service</dt>
        <dd>
          <When at={schedule.firstDay} /> {schedule.lastDay ? <>to <When at={schedule.lastDay} /></> : 'on'}
        </dd>
        <dt>Fees</dt>
        <dd className="cb-figures">{schedule.rows.toLocaleString('en-US')}</dd>
      </dl>
      {schedule.status === 'REFUSED' ? <BadRows rows={schedule.badRows} /> : null}
      {schedule.status === 'CHECKED' ? <p>{schedule.practiceId ? 'Every price is right. New charges of the practice begin with them.' : 'Every fee is right. It counts as soon as a contract that names it is in use.'}</p> : null}
      {schedule.status === 'ACTIVE' ? <p>A contract pays by these fees, so they do not change any more. Add the next version for new amounts.</p> : null}
      {writes && schedule.status !== 'ACTIVE' ? (
        <FileStep
          isFirst={schedule.status === 'UPLOADED'}
          header="code,modifier,place_of_service,amount"
          running="Every fee is checked."
          onLoad={async (file) => {
            client.setQueryData(getGetFeeScheduleQueryKey(id), await loadFeeSchedule(id, file))
            void client.invalidateQueries({ queryKey: getListFeeSchedulesQueryKey() })
          }}
        />
      ) : null}
    </>
  )
}
