import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { addPractice, getGetMeQueryKey, getListPracticesQueryKey, type NewPractice } from '../../target/generated/billing'
import { FormField, FormPage, Input, PageHeader } from '../ui'
import { matches } from './fields'
import { PracticeFields } from './PracticeFields'

export function NewPracticePage() {
  const client = useQueryClient()
  const navigate = useNavigate()

  async function add(practice: NewPractice) {
    const { id } = await addPractice(practice)
    void client.invalidateQueries({ queryKey: getListPracticesQueryKey() })
    void client.invalidateQueries({ queryKey: getGetMeQueryKey() })
    await navigate(`/admin/practices/${id}`)
  }

  return (
    <>
      <PageHeader title="Add practice" />
      <FormPage<NewPractice> submit="Add practice" saved="Practice added" onSave={add}>
        <FormField name="code" label="Short code, stays for good" check={matches(/^[A-Z0-9]{2,12}$/, 'Write 2 to 12 capital letters or digits.')}>
          <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} />
        </FormField>
        <PracticeFields />
      </FormPage>
    </>
  )
}
