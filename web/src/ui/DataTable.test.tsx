import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { useAddress } from './address'
import { DataTable, type Column, type ListAnswer } from './DataTable'
import type { Filter } from './FilterBar'
import { UiContext } from './settings'
import { show } from './testing'

interface Claim {
  id: string
  patient: string
  charged: number
}

const COLUMNS: Column<Claim>[] = [
  { name: 'patient', title: 'Patient', type: 'text', value: (claim) => claim.patient, sortable: true },
  { name: 'charged', title: 'Charged', type: 'amount', value: (claim) => claim.charged },
  { name: 'number', title: 'Number', type: 'id', value: (claim) => claim.id, optional: true },
]

const CLAIMS: Claim[] = [
  { id: 'CB-1', patient: 'Rosalind Achterberg', charged: 5258 },
  { id: 'CB-2', patient: 'x'.repeat(200), charged: -120410 },
]

function table(answer: Partial<ListAnswer<Claim>> = {}, more: Partial<Parameters<typeof DataTable<Claim>>[0]> = {}) {
  return (
    <DataTable
      name="claims"
      label="Claims"
      answer={{ data: CLAIMS, error: null, isPending: false, dataUpdatedAt: Date.UTC(2026, 11, 23, 8), refetch: vi.fn(), ...answer }}
      columns={COLUMNS}
      rowId={(claim) => claim.id}
      empty={{ title: 'No claims yet' }}
      detail={{ title: (claim) => claim.id, body: (claim) => <p>Claim of {claim.patient}</p> }}
      {...more}
    />
  )
}

function row(name: string) {
  return screen.getByText(name).closest('tr') as HTMLTableRowElement
}

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

test('sorting is written into the address and read back from it', async () => {
  const { address } = show(table())
  await userEvent.click(screen.getByRole('columnheader', { name: 'Patient' }))
  expect(address()).toBe('?sort=patient')
  await userEvent.click(screen.getByRole('columnheader', { name: 'Patient' }))
  expect(address()).toBe('?sort=-patient')
  cleanup()

  show(table(), '/?sort=-patient')
  expect(screen.getByRole('columnheader', { name: 'Patient' }).getAttribute('aria-sort')).toBe('descending')
})

test('Enter opens the row, Escape closes it and the focus is back on the row', async () => {
  const { address } = show(table())
  row('Rosalind Achterberg').focus()
  await userEvent.keyboard('{Enter}')
  expect(await screen.findByText('Claim of Rosalind Achterberg')).toBeTruthy()
  expect(address()).toBe('?open=CB-1')

  await userEvent.keyboard('{Escape}')
  expect(address()).toBe('')
  await vi.waitFor(() => {
    expect(document.activeElement).toBe(row('Rosalind Achterberg'))
  })
})

test('a link with an open row shows its drawer', async () => {
  show(table(), '/?open=CB-1')
  expect(await screen.findByText('Claim of Rosalind Achterberg')).toBeTruthy()
})

test('a link to a row that is not on this page says so', async () => {
  show(table(), '/?open=CB-9')
  expect(await screen.findByText('This entry is not on this page')).toBeTruthy()
})

test('an open row stays open when a new answer no longer has it', async () => {
  function Page() {
    const [claims, setClaims] = useState(CLAIMS)
    return (
      <>
        <button
          onClick={() => {
            setClaims([])
          }}
        >
          New answer
        </button>
        {table({ data: claims })}
      </>
    )
  }
  show(<Page />, '/?open=CB-1')
  await screen.findByText('Claim of Rosalind Achterberg')
  await userEvent.click(screen.getByText('New answer'))
  expect(screen.getByText('No claims yet')).toBeTruthy()
  expect(screen.getByText('Claim of Rosalind Achterberg')).toBeTruthy()
})

test('a row of the last answer does not open while the next answer is on its way', async () => {
  function Page() {
    const [asked, setAsked] = useState(false)
    return (
      <>
        <button
          onClick={() => {
            setAsked(true)
          }}
        >
          Other client
        </button>
        {table(asked ? { data: undefined, isPending: true } : {})}
      </>
    )
  }
  const { address } = show(<Page />)
  await userEvent.click(screen.getByText('Other client'))
  await userEvent.click(row('Rosalind Achterberg'))
  row('Rosalind Achterberg').focus()
  await userEvent.keyboard('{Enter}')
  expect(address()).toBe('')
  expect(screen.queryByRole('dialog')).toBeNull()
})

test('a detail that throws leaves the table, and the next row opens', async () => {
  vi.spyOn(console, 'error').mockImplementation(() => undefined)
  const detail = {
    title: (claim: Claim) => claim.id,
    body: (claim: Claim) => {
      if (claim.id === 'CB-1') throw new Error('bug')
      return <p>Claim {claim.id}</p>
    },
  }
  show(table({}, { detail }), '/?open=CB-1')
  expect(await screen.findByText('This part of the page stopped working')).toBeTruthy()
  row('Rosalind Achterberg').focus()
  await userEvent.keyboard('{Escape}')
  row('x'.repeat(200)).focus()
  await userEvent.keyboard('{Enter}')
  expect(await screen.findByText('Claim CB-2')).toBeTruthy()
})

test('opening and closing rows adds nothing to walk back through', async () => {
  const { address, back } = show(table())
  await userEvent.click(screen.getByRole('columnheader', { name: 'Patient' }))
  row('Rosalind Achterberg').focus()
  await userEvent.keyboard('{Enter}')
  await screen.findByText('Claim of Rosalind Achterberg')
  await userEvent.keyboard('{Escape}')
  expect(address()).toBe('?sort=patient')
  await act(back)
  expect(address()).toBe('')
})

test('marking a name to copy it does not open the row', async () => {
  const { address } = show(table())
  const name = screen.getByText('Rosalind Achterberg')
  await userEvent.pointer([{ target: name, offset: 0, keys: '[MouseLeft>]' }, { target: name, offset: 8 }, { keys: '[/MouseLeft]' }])
  expect(getSelection()?.toString()).toBe('Rosalind')
  expect(address()).toBe('')
  await userEvent.click(name)
  expect(address()).toBe('?open=CB-1')
})

function Fetching() {
  const sort = useAddress().read('sort')
  const [answered, setAnswered] = useState<string | null>(null)
  const isPending = sort !== answered
  return (
    <>
      <button
        onClick={() => {
          setAnswered(sort)
        }}
      >
        Answer
      </button>
      {table({ data: isPending ? undefined : sort ? [...CLAIMS].reverse() : CLAIMS, isPending }, { next: isPending ? undefined : 'CB-2' })}
    </>
  )
}

test('while the next answer loads the old rows and the focus stay', async () => {
  show(<Fetching />)
  const head = screen.getByRole('columnheader', { name: 'Patient' })
  head.focus()
  fireEvent.keyDown(head, { key: 'Enter', keyCode: 13 })
  expect(screen.getByRole('status', { name: 'Loading claims' })).toBeTruthy()
  expect(screen.getByRole('group', { name: 'Claims' }).getAttribute('aria-busy')).toBe('true')
  expect(screen.getByText('Rosalind Achterberg')).toBeTruthy()
  expect(document.activeElement).toBe(head)
  await userEvent.click(screen.getByRole('button', { name: 'Answer' }))
  expect(screen.queryByRole('status', { name: 'Loading claims' })).toBeNull()
  expect(screen.getByRole('group', { name: 'Claims' }).getAttribute('aria-busy')).toBe('false')
  expect(screen.getByRole('columnheader', { name: 'Patient' })).toBe(head)
})

test('turning the page moves the focus to the start of the list', async () => {
  show(table({}, { next: 'CB-2' }))
  await userEvent.click(screen.getByRole('button', { name: 'Next page' }))
  expect(document.activeElement).toBe(screen.getByRole('group', { name: 'Claims' }))
})

test('the rows of one table are never shown for another one', () => {
  const view = show(<Swap />)
  fireEvent.click(view.getByRole('button', { name: 'Other table' }))
  expect(screen.queryByText('Rosalind Achterberg')).toBeNull()
  expect(screen.getByRole('status', { name: 'Loading claims' })).toBeTruthy()
})

function Swap() {
  const [other, setOther] = useState(false)
  return (
    <>
      <button
        onClick={() => {
          setOther(true)
        }}
      >
        Other table
      </button>
      {table({ data: other ? undefined : CLAIMS, isPending: other }, { name: other ? 'denials' : 'claims' })}
    </>
  )
}

test('two tables on one page keep their own places', async () => {
  const { address } = show(
    <>
      {table({}, { next: 'CB-2' })}
      {table({}, { next: 'D-2', name: 'denials', label: 'Denials', prefix: 'denials' })}
    </>,
  )
  const denials = within(screen.getByRole('group', { name: 'Denials' }))
  await userEvent.click(denials.getByRole('columnheader', { name: 'Patient' }))
  await userEvent.click(denials.getByRole('button', { name: 'Next page' }))
  expect(address()).toBe('?denials.sort=patient&denials.cursor=D-2')
  expect(within(screen.getByRole('group', { name: 'Claims' })).getByRole('columnheader', { name: 'Patient' }).getAttribute('aria-sort')).toBeNull()
})

test('Back after closing a row does not open it again', async () => {
  const { address, back } = show(table(), '/?sort=patient')
  row('Rosalind Achterberg').focus()
  await userEvent.keyboard('{Enter}')
  await screen.findByText('Claim of Rosalind Achterberg')
  await userEvent.keyboard('{Escape}')
  await act(back)
  expect(address()).toBe('?sort=patient')
})

const FILTERS: Filter[] = [{ type: 'search', name: 'q', label: 'Patient name' }]

test('filters without a match do not claim that there is no data', () => {
  show(table({ data: [] }, { filters: FILTERS }), '/?q=zzz')
  expect(screen.getByText('Nothing matches these filters')).toBeTruthy()
  expect(screen.queryByText('No claims yet')).toBeNull()
})

test('a parameter that is no filter of this table does not hide that there is no data', () => {
  show(table({ data: [] }, { filters: FILTERS }), '/?tab=late')
  expect(screen.getByText('No claims yet')).toBeTruthy()
})

test('the filters stay in view while the rows load', () => {
  show(table({ data: undefined, isPending: true }, { filters: FILTERS }))
  expect(screen.getByLabelText('Patient name')).toBeTruthy()
  expect(screen.getByRole('status', { name: 'Loading claims' })).toBeTruthy()
})

test('a number shows its unit, and a missing one is not a zero', () => {
  const columns: Column<Claim>[] = [{ name: 'tries', title: 'Tries', type: 'number', unit: 'ms', value: (claim) => (claim.charged > 0 ? 0 : null) }]
  show(table({}, { columns }))
  expect(screen.getAllByRole('cell').map(({ textContent }) => textContent)).toEqual(['0 ms', '–'])
  expect(screen.getByText('0 ms').closest('td')?.style.textAlign).toBe('right')
})

test('a table without optional columns has no empty bar above it', () => {
  const { container } = show(table({}, { columns: COLUMNS.slice(0, 2) }))
  expect(container.querySelector('.cb-table-tools')).toBeNull()
})

test.each([2, 201])('head and %i rows are one table for a screen reader', (count) => {
  const many = Array.from({ length: count }, (_, number) => ({ id: `CB-${String(number)}`, patient: `Patient ${String(number)}`, charged: 100 }))
  show(table({ data: many }))
  const whole = screen.getByRole('table', { name: 'Claims' })
  expect(whole.getAttribute('aria-rowcount')).toBe(String(count + 1))
  expect(within(whole).getAllByRole('columnheader')).toHaveLength(3)
  const first = within(whole).getByText('Patient 0').closest('[role=row]') as HTMLElement
  expect(first.getAttribute('aria-rowindex')).toBe('2')
  expect(within(first).getAllByRole('cell')).toHaveLength(3)
  expect(screen.getAllByRole('table')).toHaveLength(1)
})

test('copying a number does not open the row', async () => {
  const { address } = show(table())
  await userEvent.click(screen.getByRole('button', { name: 'Copy CB-1' }))
  await userEvent.keyboard('{Enter}')
  expect(address()).toBe('')
})

test('a very long name stays on one line and is whole in the title', () => {
  show(table())
  const name = screen.getByText('x'.repeat(200))
  expect(name.className).toBe('cb-one-line')
  expect(name.title).toBe('x'.repeat(200))
})

test('amounts are right aligned and exact', () => {
  show(table())
  const cell = screen.getByText((text) => text.replace(/\s/g, ' ') === '-$1,204.10').closest('td')
  expect(cell?.style.textAlign).toBe('right')
})

test('paging keeps the sort order, and a new sort order starts at the first page', async () => {
  const { address } = show(table({}, { next: 'CB-2' }), '/?sort=patient')
  await userEvent.click(screen.getByRole('button', { name: 'Next page' }))
  expect(address()).toBe('?sort=patient&cursor=CB-2')
  await userEvent.click(screen.getByRole('columnheader', { name: 'Patient' }))
  expect(address()).toBe('?sort=-patient')
})

test('an empty later page leads back to the first one', async () => {
  const { address } = show(table({ data: [] }), '/?cursor=CB-9')
  expect(screen.getByText('There is nothing on this page any more')).toBeTruthy()
  await userEvent.click(screen.getByRole('button', { name: 'First page' }))
  expect(address()).toBe('')
  expect(screen.getByText('No claims yet')).toBeTruthy()
})

test('an empty first page with more behind it still leads on', async () => {
  const { address } = show(table({ data: [] }, { next: 'CB-2' }))
  expect(screen.queryByText('No claims yet')).toBeNull()
  await userEvent.click(screen.getByRole('button', { name: 'Next page' }))
  expect(address()).toBe('?cursor=CB-2')
})

test('hidden columns are remembered for the user and the table', async () => {
  show(table())
  await userEvent.click(screen.getByRole('button', { name: 'Columns' }))
  await userEvent.click(await screen.findByRole('checkbox', { name: 'Number' }))
  expect(screen.queryByRole('columnheader', { name: 'Number' })).toBeNull()
  expect(localStorage.getItem('cb.hidden.rosa.claims')).toBe('["number"]')
  cleanup()

  show(table())
  expect(screen.queryByRole('columnheader', { name: 'Number' })).toBeNull()
})

test('another user of the same browser has their own columns', () => {
  localStorage.setItem('cb.hidden.rosa.claims', '["number"]')
  const page = (user: string) => (
    <UiContext value={{ locale: 'en-US', zone: 'America/Chicago', user }}>
      <MemoryRouter>{table()}</MemoryRouter>
    </UiContext>
  )
  const view = render(page('rosa'))
  expect(screen.queryByRole('columnheader', { name: 'Number' })).toBeNull()
  view.rerender(page('milo'))
  expect(screen.getByRole('columnheader', { name: 'Number' })).toBeTruthy()
})

test.each(['not json', '{"number":true}', '[1]'])('a broken memory of columns is ignored: %s', (kept) => {
  localStorage.setItem('cb.hidden.rosa.claims', kept)
  show(table())
  expect(screen.getByRole('columnheader', { name: 'Number' })).toBeTruthy()
})

test('a browser that keeps nothing still hides the column', async () => {
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
    throw new DOMException('full', 'QuotaExceededError')
  })
  show(table())
  await userEvent.click(screen.getByRole('button', { name: 'Columns' }))
  await userEvent.click(await screen.findByRole('checkbox', { name: 'Number' }))
  expect(screen.queryByRole('columnheader', { name: 'Number' })).toBeNull()
})

test('old rows stay in view with their time when the server fails', async () => {
  const refetch = vi.fn()
  show(table({ error: new Error('The server cannot be reached.'), refetch }))
  const notice = screen.getByRole('alert')
  expect(notice.textContent).toContain('Shown as of Dec 23, 2026, 02:00 AM CST')
  expect(screen.getByText('Rosalind Achterberg')).toBeTruthy()
  await userEvent.click(within(notice).getByRole('button', { name: 'Try again' }))
  expect(refetch).toHaveBeenCalledOnce()
})

test('a list of 201 rows draws only the rows in view', () => {
  const many = Array.from({ length: 201 }, (_, number) => ({ id: `CB-${String(number)}`, patient: `Patient ${String(number)}`, charged: 100 }))
  show(table({ data: many }))
  expect(screen.getByText('Patient 0')).toBeTruthy()
  expect(screen.queryByText('Patient 200')).toBeNull()
})

test('a part that throws leaves the rest of the page alone', async () => {
  vi.spyOn(console, 'error').mockImplementation(() => undefined)
  const broken: Column<Claim>[] = [{ name: 'x', title: 'X', type: 'text', value: () => { throw new Error('bug') } }]
  show(
    <>
      <p>Rest of the page</p>
      <DataTable
        name="broken"
        label="Claims"
        answer={{ data: CLAIMS, error: null, isPending: false, dataUpdatedAt: 0, refetch: vi.fn() }}
        columns={broken}
        rowId={(claim) => claim.id}
        empty={{ title: 'No claims yet' }}
      />
    </>,
  )
  await act(() => Promise.resolve())
  expect(screen.getByText('This part of the page stopped working')).toBeTruthy()
  expect(screen.getByText('Rest of the page')).toBeTruthy()
})

test('there is no choice of columns while there are no rows', () => {
  show(table({ data: [] }))
  expect(screen.queryByRole('button', { name: 'Columns' })).toBeNull()
})

test('a table without a link can be reached and scrolled by keyboard', () => {
  const rest = COLUMNS.slice(0, 2)
  const reached = (more: object) => {
    const { container, unmount } = render(<MemoryRouter>{table({}, { columns: rest, ...more })}</MemoryRouter>)
    const places = [...container.querySelectorAll('.ant-table-row')].map((row) => row.getAttribute('tabindex'))
    unmount()
    return places
  }
  expect(reached({ detail: undefined })).toEqual(['0', null])
  expect(reached({})).toEqual(['0', '0'])
})
