import { useQueryClient } from '@tanstack/react-query'
import { useParams } from 'react-router'
import { changeProvider, getGetProviderQueryKey, getListProvidersQueryKey, useGetProvider, type Provider, type ProviderChange } from '../../target/generated/billing'
import { asRead, isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { FormField, FormPage, PageHeader, Select, StateView, StatusTag } from '../ui'
import { ProviderFields } from './ProviderFields'
import { ACTIVE_STATES } from './words'

const STATES = [
  { value: 'ACTIVE', label: 'In use' },
  { value: 'INACTIVE', label: 'Not in use, no new claims' },
]

const valuesOf = ({ firstName, lastName, taxonomy, status }: Provider): ProviderChange => ({ firstName, lastName, status, ...(taxonomy ? { taxonomy } : {}) })

export function ProviderPage() {
  const { id = '' } = useParams()
  const { me, may } = useSession()
  const client = useQueryClient()
  const { data: provider, error, isPending, refetch } = useGetProvider<Provider, Error>(id)

  async function save({ taxonomy, ...change }: ProviderChange, version: number) {
    const saved = await changeProvider(id, { ...change, ...(taxonomy ? { taxonomy } : {}) }, asRead(version))
    client.setQueryData(getGetProviderQueryKey(id), saved)
    void client.invalidateQueries({ queryKey: getListProvidersQueryKey() })
    return saved.version
  }

  async function newer() {
    const { data } = await refetch({ throwOnError: true })
    if (!data) throw new Error('This provider could not be read.')
    return { values: valuesOf(data), version: data.version }
  }

  if (isPending) return <StateView kind="loading" shape="form" label="Loading the provider" />
  if (!provider) {
    return isMissing(error) ? (
      <EntryNotFound what="provider" list="the list of providers" />
    ) : (
      <StateView kind="error" title="This provider could not be loaded" failure={error} onRetry={refetch} />
    )
  }
  return (
    <>
      <PageHeader title={`${provider.firstName} ${provider.lastName}`}>
        <p className="cb-facts-line">
          <StatusTag state={provider.status} states={ACTIVE_STATES} />
          <span className="cb-figures">NPI {provider.npi}</span>
          <span>{me.practices.find((practice) => practice.id === provider.practiceId)?.name ?? 'Closed practice'}</span>
        </p>
      </PageHeader>
      {may('reference.write') ? (
        <FormPage<ProviderChange> submit="Save provider" saved="Provider saved" initial={valuesOf(provider)} version={provider.version} onSave={save} onLoadNewer={newer}>
          <ProviderFields />
          <FormField name="status" label="State">
            <Select options={STATES} />
          </FormField>
        </FormPage>
      ) : (
        <dl className="cb-facts">
          <dt>Taxonomy</dt>
          <dd>{provider.taxonomy ?? 'Not set'}</dd>
        </dl>
      )}
    </>
  )
}
