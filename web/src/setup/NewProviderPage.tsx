import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { addProvider, getListProvidersQueryKey, type NewProvider } from '../../target/generated/billing'
import { filled, matches } from '../admin/fields'
import { usePracticeInView } from '../session/PracticeSwitch'
import { useSession } from '../session/session'
import { FormField, FormPage, Input, PageHeader, Select } from '../ui'
import { ProviderFields } from './ProviderFields'

export function NewProviderPage() {
  const { me } = useSession()
  const { inView } = usePracticeInView()
  const client = useQueryClient()
  const navigate = useNavigate()
  const [only, ...others] = me.practices
  const practice = inView ?? (others.length === 0 ? only : undefined)

  async function add({ taxonomy, ...provider }: NewProvider) {
    const { id } = await addProvider({ ...provider, ...(taxonomy ? { taxonomy } : {}) })
    void client.invalidateQueries({ queryKey: getListProvidersQueryKey() })
    await navigate(`/setup/providers/${id}`)
  }

  return (
    <>
      <PageHeader title="Add provider" />
      <FormPage<NewProvider> submit="Add provider" saved="Provider added" initial={practice ? { practiceId: practice.id } : {}} onSave={add}>
        <FormField name="practiceId" label="Practice, stays for good" check={filled('the practice')}>
          <Select placeholder="Pick a practice" optionFilterProp="label" showSearch options={me.practices.map(({ id, name }) => ({ value: id, label: name }))} />
        </FormField>
        <FormField name="npi" label="NPI, stays for good" check={matches(/^\d{10}$/, 'Write the 10 digits of the NPI.')}>
          <Input autoComplete="off" inputMode="numeric" maxLength={10} />
        </FormField>
        <ProviderFields />
      </FormPage>
    </>
  )
}
