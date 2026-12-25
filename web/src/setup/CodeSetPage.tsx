import { useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { useParams } from 'react-router'
import { activateCodeSet, getGetCodeSetQueryKey, getListCodeSetsQueryKey, loadCodeSet, useGetCodeSet, type CodeKind, type CodeSet } from '../../target/generated/billing'
import { isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ActionButton, PageHeader, StateView, StatusTag, When } from '../ui'
import { SET_STATES } from './CodeSetsPage'
import { CODE_KINDS } from './words'

const TEXTS = 'code,description,effective_from,effective_to'
const HEADERS: Partial<Record<CodeKind, string>> = {
  PAIR_EDIT: 'column_one,column_two,modifier_allowed,effective_from,effective_to',
  UNIT_EDIT: 'code,max_units,basis',
}

function FileStep({ set, onLoaded }: { set: CodeSet; onLoaded: (set: CodeSet) => void }) {
  const [file, setFile] = useState<File>()
  const id = useId()
  return (
    <section>
      <h2>{set.status === 'UPLOADED' ? 'Load the file' : 'Load another file'}</h2>
      <div className="cb-field cb-file">
        <label htmlFor={id}>CSV in UTF-8, up to 200 MB, with this first line:</label>
        <code>{HEADERS[set.kind] ?? TEXTS}</code>
        <input
          id={id}
          type="file"
          accept=".csv,text/csv"
          onChange={({ target }) => {
            setFile(target.files?.[0])
          }}
        />
      </div>
      <ActionButton
        action="Load and check"
        running="Every row is checked. A list of millions of rows takes a minute."
        disabled={!file}
        onAct={async () => {
          if (file) onLoaded(await loadCodeSet(set.id, file))
        }}
      />
    </section>
  )
}

function Result({ set, onActive }: { set: CodeSet; onActive?: ((set: CodeSet) => void) | undefined }) {
  if (set.status === 'REFUSED') {
    return (
      <section>
        <h2>{set.badRows.length < 100 ? 'These rows are wrong' : 'The first 100 wrong rows'}</h2>
        <p>Nothing of the file was kept. Repair the rows and load it again.</p>
        <dl className="cb-facts">
          {set.badRows.map(({ line, detail }, row) => (
            <div key={row} className="cb-fact">
              <dt className="cb-figures">{line ? `Line ${String(line)}` : 'File'}</dt>
              <dd dir="auto">{detail}</dd>
            </div>
          ))}
        </dl>
      </section>
    )
  }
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
      {writes && set.status !== 'ACTIVE' && set.status !== 'RETIRED' ? <FileStep set={set} onLoaded={changed} /> : null}
    </>
  )
}
