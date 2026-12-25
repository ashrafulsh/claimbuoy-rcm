import { keepPreviousData } from '@tanstack/react-query'
import { useFindCodes, useListCodeSets, type CodeKind, type CodeList, type CodeSet, type CodeSetPage as Page } from '../../target/generated/billing'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, FilterBar, PageHeader, StateView, useAddress, type Column, type Filter, type StateMap } from '../ui'
import { dayIn } from './rules'
import { choices, CODE_KINDS } from './words'

export const SET_STATES: StateMap = {
  UPLOADED: { word: 'waits for its file', tone: 'waiting' },
  CHECKED: { word: 'checked, not in use', tone: 'attention' },
  ACTIVE: { word: 'in use', tone: 'good' },
  RETIRED: { word: 'replaced', tone: 'quiet' },
  REFUSED: { word: 'refused', tone: 'danger' },
}

const COLUMNS: Column<CodeSet>[] = [
  { name: 'kind', title: 'Holds', type: 'text', width: 220, value: ({ kind }) => CODE_KINDS[kind], to: ({ id }) => `/setup/codes/${id}` },
  { name: 'name', title: 'List', type: 'text', value: ({ name }) => name },
  { name: 'version', title: 'Version', type: 'text', width: 110, value: ({ version }) => version },
  { name: 'first', title: 'From', type: 'time', width: 130, value: ({ firstDay }) => firstDay },
  { name: 'last', title: 'To', type: 'time', width: 130, value: ({ lastDay }) => lastDay },
  { name: 'rows', title: 'Rows', type: 'number', unit: '', width: 110, value: ({ rows }) => rows },
  { name: 'attested', title: 'Licence confirmed by', type: 'text', width: 200, value: ({ attestedBy }) => attestedBy },
  { name: 'state', title: 'State', type: 'state', width: 190, value: ({ status }) => status, states: SET_STATES },
]

const LOOK_UP = 'code'
const WITHOUT_TEXT: CodeKind[] = ['PAIR_EDIT', 'UNIT_EDIT']
const SEARCH: Filter[] = [
  { type: 'choice', name: 'kind', label: 'Kind', without: CODE_KINDS.PROCEDURE, options: choices(CODE_KINDS).filter(({ value }) => value !== 'PROCEDURE' && !WITHOUT_TEXT.includes(value)) },
  { type: 'search', name: 'q', label: 'Code or words' },
]

function Found({ kind, text }: { kind: CodeKind; text: string }) {
  const { data, error, refetch } = useFindCodes<CodeList, Error>({ kind, q: text, day: dayIn(Intl.DateTimeFormat().resolvedOptions().timeZone) }, { query: { placeholderData: keepPreviousData } })
  if (error) return <StateView kind="error" title="The codes could not be searched" failure={error} onRetry={refetch} />
  if (!data) return <StateView kind="loading" label="Searching the codes" />
  if (data.items.length === 0) {
    return (
      <StateView kind="empty" title="No code found">
        <p>Only lists that are in use today are searched.</p>
      </StateView>
    )
  }
  return (
    <dl className="cb-facts" aria-label="Codes found">
      {data.items.map(({ code, description }) => (
        <div key={code} className="cb-fact">
          <dt className="cb-figures">{code}</dt>
          <dd dir="auto">{description}</dd>
        </div>
      ))}
    </dl>
  )
}

export function CodeSetsPage() {
  const { may } = useSession()
  const cursor = useAddress().read('cursor')
  const { read } = useAddress(LOOK_UP)
  const text = read('q')?.trim()
  const { data, error, isPending, dataUpdatedAt, refetch } = useListCodeSets<Page, Error>(cursor ? { cursor } : {})
  return (
    <>
      <PageHeader title="Code lists" action={may('reference.write') ? <ButtonLink to="/setup/codes/new">Add code list</ButtonLink> : undefined}>
        <span>Codes belong to their owners. Load a list only if your organization holds its licence.</span>
      </PageHeader>
      <section>
        <h2>Look up a code</h2>
        <div className="cb-table-tools">
          <FilterBar filters={SEARCH} prefix={LOOK_UP} />
        </div>
        {text ? <Found kind={(read('kind') as CodeKind | null) ?? 'PROCEDURE'} text={text} /> : null}
      </section>
      <section>
        <h2>Lists</h2>
        <DataTable
          name="code-sets"
          label="Code lists"
          answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
          next={data?.next}
          columns={COLUMNS}
          rowId={({ id }) => id}
          empty={{ title: 'No code list yet', next: may('reference.write') ? <p>Add the lists your organization has a licence for.</p> : undefined }}
        />
      </section>
    </>
  )
}
