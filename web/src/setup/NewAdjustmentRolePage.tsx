import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { addAdjustmentRole, getListAdjustmentRolesQueryKey, type NewAdjustmentRole } from '../../target/generated/billing'
import { matches, picked } from '../admin/fields'
import { FormField, FormPage, Input, PageHeader, Select } from '../ui'
import { PayerChoice } from './PayerChoice'
import { choices, GROUPS, MEANINGS } from './words'

export function NewAdjustmentRolePage() {
  const client = useQueryClient()
  const navigate = useNavigate()

  async function add({ payerId, ...reason }: NewAdjustmentRole) {
    await addAdjustmentRole({ ...reason, ...(payerId ? { payerId } : {}) })
    void client.invalidateQueries({ queryKey: getListAdjustmentRolesQueryKey() })
    await navigate('/setup/adjustment-roles')
  }

  return (
    <>
      <PageHeader title="Add adjustment reason" />
      <FormPage<NewAdjustmentRole> submit="Add reason" saved="Reason added" onSave={add}>
        <FormField name="group" label="Group" check={picked('the group')}>
          <Select placeholder="Pick a group" options={choices(GROUPS)} />
        </FormField>
        <FormField name="reasonCode" label="Reason" check={matches(/^[A-Z0-9]{1,5}$/, 'Write 1 to 5 capital letters or digits.')}>
          <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={5} />
        </FormField>
        <FormField name="role" label="Counts as" check={picked('the meaning')}>
          <Select placeholder="Pick a meaning" options={choices(MEANINGS)} />
        </FormField>
        <FormField name="payerId" label="For">
          <PayerChoice />
        </FormField>
      </FormPage>
    </>
  )
}
