import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { changeTaxId, getGetTaxIdQueryKey, readTaxId, useGetTaxId, type MaskedTaxId, type TaxId } from '../../target/generated/billing'
import { ActionButton, FormField, FormPage, Input, StateView } from '../ui'
import { matches } from './fields'

export function TaxIdPart({ practice, writes }: { practice: string; writes: boolean }) {
  const client = useQueryClient()
  const { data, error, isPending, refetch } = useGetTaxId<MaskedTaxId, Error>(practice)
  const [full, setFull] = useState<string>()

  async function save({ taxId }: TaxId) {
    client.setQueryData(getGetTaxIdQueryKey(practice), await changeTaxId(practice, { taxId }))
    setFull(undefined)
  }

  if (isPending) return <StateView kind="loading" label="Loading the tax id" />
  if (!data) return <StateView kind="error" title="The tax id could not be loaded" failure={error} onRetry={refetch} />
  return (
    <section>
      <h2>Tax id</h2>
      <dl className="cb-facts">
        <dt>Stored</dt>
        <dd className="cb-figures">{full ?? data.masked ?? 'Not set'}</dd>
      </dl>
      {writes && data.masked && !full ? (
        <ActionButton
          action="Show all digits"
          running="Your name goes into the audit trail."
          onAct={async () => {
            setFull((await readTaxId(practice)).taxId)
          }}
        />
      ) : null}
      {writes ? (
        <FormPage<TaxId> submit="Save tax id" saved="Tax id saved" onSave={save}>
          <FormField name="taxId" label="New tax id" check={matches(/^\d{9}$/, 'Write the 9 digits of the tax id.')}>
            <Input autoComplete="off" inputMode="numeric" maxLength={9} />
          </FormField>
        </FormPage>
      ) : null}
    </section>
  )
}
