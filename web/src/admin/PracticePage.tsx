import { useQueryClient } from '@tanstack/react-query'
import { useParams } from 'react-router'
import {
  changePractice,
  getGetMeQueryKey,
  getGetPracticeQueryKey,
  getListPracticesQueryKey,
  useGetPractice,
  type Practice,
  type PracticeChange,
} from '../../target/generated/billing'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { FormField, FormPage, PageHeader, Select, StateView, StatusTag } from '../ui'
import { asRead, isMissing } from './fields'
import { PracticeFields } from './PracticeFields'
import { PRACTICE_STATES } from './PracticesPage'
import { TaxIdPart } from './TaxIdPart'

const STATES = [
  { value: 'ACTIVE', label: 'Open' },
  { value: 'CLOSED', label: 'Closed, no new work' },
]

const valuesOf = ({ name, npi, timeZone, status }: Practice): PracticeChange => ({ name, npi, timeZone, status })

export function PracticePage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const client = useQueryClient()
  const { data: practice, error, isPending, refetch } = useGetPractice<Practice, Error>(id)

  async function save(values: PracticeChange, version: number) {
    const saved = await changePractice(id, values, asRead(version))
    client.setQueryData(getGetPracticeQueryKey(id), saved)
    void client.invalidateQueries({ queryKey: getListPracticesQueryKey() })
    void client.invalidateQueries({ queryKey: getGetMeQueryKey() })
    return saved.version
  }

  async function newer() {
    const { data } = await refetch({ throwOnError: true })
    if (!data) throw new Error('This practice could not be read.')
    return { values: valuesOf(data), version: data.version }
  }

  if (isPending) return <StateView kind="loading" shape="form" label="Loading the practice" />
  if (!practice) {
    return isMissing(error) ? (
      <EntryNotFound what="practice" list="the list of practices" />
    ) : (
      <StateView kind="error" title="This practice could not be loaded" failure={error} onRetry={refetch} />
    )
  }
  return (
    <>
      <PageHeader title={practice.name}>
        <p className="cb-facts-line">
          <StatusTag state={practice.status} states={PRACTICE_STATES} />
          <span>{practice.code}</span>
        </p>
      </PageHeader>
      {may('practice.write') ? (
        <FormPage<PracticeChange>
          submit="Save practice"
          saved="Practice saved"
          initial={valuesOf(practice)}
          version={practice.version}
          onSave={save}
          onLoadNewer={newer}
        >
          <PracticeFields />
          <FormField name="status" label="State">
            <Select options={STATES} />
          </FormField>
        </FormPage>
      ) : (
        <dl className="cb-facts">
          <dt>NPI</dt>
          <dd>{practice.npi}</dd>
          <dt>Time zone</dt>
          <dd>{practice.timeZone}</dd>
        </dl>
      )}
      <TaxIdPart practice={id} writes={may('practice.write')} />
    </>
  )
}
