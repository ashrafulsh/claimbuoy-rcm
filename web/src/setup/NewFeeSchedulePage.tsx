import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { addFeeSchedule, getListFeeSchedulesQueryKey, type NewFeeSchedule } from '../../target/generated/billing'
import { filled, matches, picked } from '../admin/fields'
import { useSession } from '../session/session'
import { DayInput, FormField, FormPage, Input, PageHeader, Select, useField } from '../ui'
import { PayerChoice } from './PayerChoice'

interface Values extends NewFeeSchedule {
  of: 'PAYER' | 'PRACTICE'
}

const WHOSE = [
  { value: 'PAYER', label: 'What a payer pays' },
  { value: 'PRACTICE', label: 'What a practice charges' },
]

function Whose() {
  const { practices } = useSession().me
  const isPrices = useField(['of']) === 'PRACTICE'
  return (
    <>
      <FormField name="of" label="Which amounts">
        <Select options={WHOSE} />
      </FormField>
      {isPrices ? (
        <FormField name="practiceId" label="Practice, stays for good" check={picked('the practice')}>
          <Select placeholder="Pick a practice" options={practices.map(({ id, code, name }) => ({ value: id, label: `${name} (${code})` }))} />
        </FormField>
      ) : (
        <>
          <FormField name="payerId" label="Payer, stays for good" check={picked('the payer')}>
            <PayerChoice placeholder="Pick a payer" />
          </FormField>
          <FormField name="name" label="Name" check={filled('the name')}>
            <Input autoComplete="off" maxLength={60} />
          </FormField>
        </>
      )}
    </>
  )
}

export function NewFeeSchedulePage() {
  const client = useQueryClient()
  const navigate = useNavigate()

  async function add({ payerId, practiceId, name, version, firstDay, lastDay }: Values) {
    const whose = practiceId ? { practiceId } : { ...(payerId ? { payerId } : {}), ...(name ? { name } : {}) }
    const { id } = await addFeeSchedule({ ...whose, version, firstDay, ...(lastDay ? { lastDay } : {}) })
    void client.invalidateQueries({ queryKey: getListFeeSchedulesQueryKey() })
    await navigate(`/setup/fee-schedules/${id}`)
  }

  return (
    <>
      <PageHeader title="Add fee schedule">
        <span>Say whose fees they are and from when they count. The file comes in the next step.</span>
      </PageHeader>
      <FormPage<Values> submit="Go on to the file" saved="Fee schedule added" initial={{ of: 'PAYER' }} onSave={add}>
        <Whose />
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
