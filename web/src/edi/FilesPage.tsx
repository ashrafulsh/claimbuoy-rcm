import { useListFiles, type Direction, type ExchangedFile, type FilePage, type FileState } from '../../target/generated/edi'
import { useSession } from '../session/session'
import { choices } from '../setup/words'
import { ButtonLink, DataTable, PageHeader, useAddress, type Column, type Filter } from '../ui'
import { FILE_STATES, REASONS, sizeOf, WAYS } from './words'

const LOOK_AGAIN_MILLIS = 10_000

const FILTERS: Filter[] = [
  { type: 'choice', name: 'direction', label: 'Way', options: choices(WAYS) },
  { type: 'choice', name: 'state', label: 'State', options: Object.entries(FILE_STATES).map(([value, { word }]) => ({ value, label: word })) },
]

const COLUMNS: Column<ExchangedFile>[] = [
  { name: 'at', title: 'Time', type: 'time', width: 190, value: ({ receivedAt }) => receivedAt },
  { name: 'name', title: 'Name', type: 'text', value: ({ name }) => name, to: ({ id }) => `/edi/files/${id}` },
  { name: 'partner', title: 'Partner', type: 'text', width: 180, value: ({ partnerName }) => partnerName },
  { name: 'way', title: 'Way', type: 'text', width: 150, value: ({ direction }) => WAYS[direction] },
  { name: 'state', title: 'State', type: 'state', width: 190, value: ({ state }) => state, states: FILE_STATES },
  { name: 'reason', title: 'Reason', type: 'text', width: 190, value: ({ reason }) => (reason ? REASONS[reason] : undefined) },
  { name: 'size', title: 'Size', type: 'text', width: 110, value: ({ bytes }) => sizeOf(bytes) },
]

export function FilesPage() {
  const { may } = useSession()
  const { read } = useAddress()
  const cursor = read('cursor')
  const direction = read('direction') as Direction | null
  const state = read('state') as FileState | null
  const { data, error, isPending, dataUpdatedAt, refetch } = useListFiles<FilePage, Error>(
    { ...(cursor ? { cursor } : {}), ...(direction ? { direction } : {}), ...(state ? { state } : {}) },
    { query: { refetchInterval: LOOK_AGAIN_MILLIS } },
  )
  return (
    <>
      <PageHeader title="Files" action={may('edi.file.write') ? <ButtonLink to="/edi/files/new">Hand in a file</ButtonLink> : undefined}>
        <span>What came from the partners and what went to them. Each file is read once.</span>
      </PageHeader>
      <DataTable
        name="files"
        label="Files"
        answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
        next={data?.next}
        columns={COLUMNS}
        filters={FILTERS}
        rowId={({ id }) => id}
        empty={{ title: 'No file yet', next: <p>Files appear here as soon as a partner offers one.</p> }}
      />
    </>
  )
}
