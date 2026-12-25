import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { addCodeSet, getListCodeSetsQueryKey, type NewCodeSet } from '../../target/generated/billing'
import { filled, matches, picked } from '../admin/fields'
import { useSession } from '../session/session'
import { DayInput, FormField, FormPage, Input, PageHeader, Select } from '../ui'
import { Tick } from './PayerFields'
import { choices, CODE_KINDS } from './words'

export function NewCodeSetPage() {
  const { me } = useSession()
  const client = useQueryClient()
  const navigate = useNavigate()

  async function add({ lastDay, ...set }: NewCodeSet) {
    const { id } = await addCodeSet({ ...set, ...(lastDay ? { lastDay } : {}) })
    void client.invalidateQueries({ queryKey: getListCodeSetsQueryKey() })
    await navigate(`/setup/codes/${id}`)
  }

  return (
    <>
      <PageHeader title="Add code list">
        <span>Say what the list is and where it comes from. Its file comes in the next step.</span>
      </PageHeader>
      <FormPage<NewCodeSet> submit="Go on to the file" saved="Code list added" initial={{ licenceAttested: false, attestedBy: me.name }} onSave={add}>
        <FormField name="kind" label="Holds" check={picked('what the list holds')}>
          <Select placeholder="Pick a kind" options={choices(CODE_KINDS)} />
        </FormField>
        <FormField name="name" label="Name of the list" check={filled('the name')}>
          <Input autoComplete="off" maxLength={120} />
        </FormField>
        <FormField name="version" label="Version" check={matches(/^[A-Za-z0-9._-]{1,30}$/, 'Write up to 30 letters, digits, dots or dashes, such as 2026-Q3.')}>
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
        <FormField name="source" label="Where the list comes from" check={filled('the source')}>
          <Input autoComplete="off" maxLength={200} />
        </FormField>
        <FormField name="licenceAttested" label="Licence" check={(value) => (value === true ? undefined : 'Confirm the licence, or do not load this list.')}>
          <Tick>My organization holds the licence for this list</Tick>
        </FormField>
        <FormField name="attestedBy" label="Confirmed by" check={filled('your name')}>
          <Input autoComplete="name" maxLength={120} />
        </FormField>
      </FormPage>
    </>
  )
}
