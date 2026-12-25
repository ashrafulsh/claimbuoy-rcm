import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { addPayer, getListPayersQueryKey, type NewPayer } from '../../target/generated/billing'
import { matches } from '../admin/fields'
import { FormField, FormPage, Input, PageHeader } from '../ui'
import { PayerFields } from './PayerFields'

export function NewPayerPage() {
  const client = useQueryClient()
  const navigate = useNavigate()

  async function add(payer: NewPayer) {
    const { id } = await addPayer(payer)
    void client.invalidateQueries({ queryKey: getListPayersQueryKey() })
    await navigate(`/setup/payers/${id}`)
  }

  return (
    <>
      <PageHeader title="Add payer" />
      <FormPage<NewPayer> submit="Add payer" saved="Payer added" initial={{ supportsAttachments: false }} onSave={add}>
        <FormField name="electronicId" label="Electronic id, stays for good" check={matches(/^[A-Z0-9]{2,20}$/, 'Write 2 to 20 capital letters or digits.')}>
          <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={20} />
        </FormField>
        <PayerFields />
      </FormPage>
    </>
  )
}
