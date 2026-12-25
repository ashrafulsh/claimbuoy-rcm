import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { addPartner, getListPartnersQueryKey, type NewPartner } from '../../target/generated/edi'
import { FormPage, PageHeader } from '../ui'
import { PartnerFields } from './PartnerFields'

export function NewPartnerPage() {
  const client = useQueryClient()
  const navigate = useNavigate()

  async function add(partner: NewPartner) {
    const { id } = await addPartner(partner)
    void client.invalidateQueries({ queryKey: getListPartnersQueryKey() })
    await navigate(`/setup/partners/${id}`)
  }

  return (
    <>
      <PageHeader title="Add partner">
        <span>The partner gives you the address, the ids and the key.</span>
      </PageHeader>
      <FormPage<NewPartner> submit="Add partner" saved="Partner added" initial={{ payerIds: [], pollSeconds: 60 }} onSave={add}>
        <PartnerFields isNew />
      </FormPage>
    </>
  )
}
