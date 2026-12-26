import { useQueryClient } from '@tanstack/react-query'
import { useParams } from 'react-router'
import { activateCodeSet, getGetCodeSetQueryKey, getListCodeSetsQueryKey, loadCodeSet, useGetCodeSet, type CodeKind, type CodeSet } from '../../target/generated/billing'
import { isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ActionButton, PageHeader, StateView, StatusTag, When } from '../ui'
import { SET_STATES } from './CodeSetsPage'
import { BadRows, FileStep } from './FileStep'
import { CODE_KINDS } from './words'

const TEXTS = 'code,description,effective_from,effective_to'
const HEADERS: Partial<Record<CodeKind, string>> = {
  CLAIM_STATUS_CATEGORY: `${TEXTS},role`,
  PAIR_EDIT: 'column_one,column_two,modifier_allowed,effective_from,effective_to',
  UNIT_EDIT: 'code,max_units,basis',
}

function Result({ set, onActive }: { set: CodeSet; onActive?: ((set: CodeSet) => void) | undefined }) {
  if (set.status === 'REFUSED') return <BadRows rows={set.badRows} />
  if (set.status !== 'CHECKED' || !onActive) return null
  return (
    <section>
      <h2>Use the list</h2>
      <p>
        Every row is right. Once in use, it serves all dates of service from <When at={set.firstDay} /> on. A list that is in use now stays for the days before.
      </p>
      <ActionButton action="Use this list" running="Switching" onAct={async () => { onActive(await activateCodeSet(set.id)) }} />
    </section>
  )
}

export function CodeSetPage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const client = useQueryClient()
  const { data: set, error, isPending, refetch } = useGetCodeSet<CodeSet, Error>(id)

  function changed(next: CodeSet) {
    client.setQueryData(getGetCodeSetQueryKey(id), next)
    void client.invalidateQueries({ queryKey: getListCodeSetsQueryKey() })
  }

  if (isPending) return <StateView kind="loading" shape="form" label="Loading the code list" />
  if (!set) {
    return isMissing(error) ? (
      <EntryNotFound what="code list" list="the code lists" />
    ) : (
      <StateView kind="error" title="This code list could not be loaded" failure={error} onRetry={refetch} />
    )
  }
  const writes = may('reference.write')
  return (
    <>
      <PageHeader title={set.name}>
        <p className="cb-facts-line">
          <StatusTag state={set.status} states={SET_STATES} />
          <span>{CODE_KINDS[set.kind]}</span>
          <span>Version {set.version}</span>
        </p>
      </PageHeader>
      <dl className="cb-facts">
        <dt>Dates of service</dt>
        <dd>
          <When at={set.firstDay} /> {set.lastDay ? <>to <When at={set.lastDay} /></> : 'on'}
        </dd>
        <dt>Rows</dt>
        <dd className="cb-figures">{set.rows.toLocaleString('en-US')}</dd>
        <dt>Comes from</dt>
        <dd dir="auto">{set.source}</dd>
        <dt>Licence</dt>
        <dd>
          Confirmed by {set.attestedBy} on <When at={set.attestedAt} plain />
        </dd>
      </dl>
      <Result set={set} onActive={writes ? changed : undefined} />
      {writes && set.status !== 'ACTIVE' && set.status !== 'RETIRED' ? (
        <FileStep
          isFirst={set.status === 'UPLOADED'}
          header={HEADERS[set.kind] ?? TEXTS}
          running="Every row is checked. A list of millions of rows takes a minute."
          onLoad={async (file) => {
            changed(await loadCodeSet(set.id, file))
          }}
        />
      ) : null}
    </>
  )
}
