import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { addFeeSchedule, getListFeeSchedulesQueryKey, type NewFeeSchedule } from '../../target/generated/billing'
import { filled, matches, picked } from '../admin/fields'
import { DayInput, FormField, FormPage, Input, PageHeader } from '../ui'
import { PayerChoice } from './PayerChoice'

export function NewFeeSchedulePage() {
  const client = useQueryClient()
  const navigate = useNavigate()

  async function add({ lastDay, ...schedule }: NewFeeSchedule) {
    const { id } = await addFeeSchedule({ ...schedule, ...(lastDay ? { lastDay } : {}) })
    void client.invalidateQueries({ queryKey: getListFeeSchedulesQueryKey() })
    await navigate(`/setup/fee-schedules/${id}`)
  }

  return (
    <>
      <PageHeader title="Add fee schedule">
        <span>Say whose fees they are and from when they count. The file comes in the next step.</span>
      </PageHeader>
      <FormPage<NewFeeSchedule> submit="Go on to the file" saved="Fee schedule added" onSave={add}>
        <FormField name="payerId" label="Payer, stays for good" check={picked('the payer')}>
          <PayerChoice placeholder="Pick a payer" />
        </FormField>
        <FormField name="name" label="Name" check={filled('the name')}>
          <Input autoComplete="off" maxLength={60} />
        </FormField>
        <FormField name="version" label="Version" check={matches(/^[A-Za-z0-9._-]{1,30}$/, 'Write up to 30 letters, digits, dots or dashes, such as 2026.')}>
          <Input autoComplete="off" maxLength={30} />
        </FormField>
        <div className="cb-pair">
          <FormField name="firstDay" label="First day of service" check={filled('the first day')}>
            <DayInput />
          </FormField>
          <FormField name="lastDay" label="Last day, empty while there is no end">
            <DayInput />
          </FormField>
        </div>
      </FormPage>
    </>
  )
}
