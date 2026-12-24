import { act, cleanup, fireEvent, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { theme } from 'antd'
import type { ReactNode } from 'react'
import { afterEach, expect, test, vi } from 'vitest'
import { Amount, AppFrame, ConfirmAction, IdText, StateView, StatusTag, When, type Area } from './index'
import { show } from './testing'

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

function textOf(part: ReactNode) {
  return show(part).container.textContent.replace(/\s/g, ' ')
}

const LONG_ID = '019430c2-7a00-7000-8000-00000000beef'

test.each<[string, ReactNode, string[]]>([
  ['empty', <StateView kind="empty" title="No claims yet"><p>Complete the charges of a visit.</p></StateView>, ['No claims yet', 'Complete the charges of a visit.']],
  ['error', <StateView kind="error" title="Not loaded" failure={{ message: 'The database is away.', traceId: LONG_ID }} onRetry={vi.fn()} />, ['Not loaded', 'The database is away.', 'Try again', `Trace id: ${LONG_ID}`]],
  ['forbidden', <StateView kind="forbidden" permission="posting.read" />, ['You may not open this page', 'posting.read']],
  ['old', <StateView kind="old" since="2026-12-23T08:00:00Z" failure={{ message: 'The server is away.' }} onRetry={vi.fn()} />, ['Shown as of Dec 23, 2026, 02:00 AM CST', 'The server is away.']],
])('the state "%s" says its words', (_name, part, words) => {
  const text = textOf(part)
  for (const word of words) expect(text).toContain(word)
})

test('the state "loading" has a name for screen readers', () => {
  show(<StateView kind="loading" label="Loading claims" shape="rows" />)
  expect(screen.getByRole('status', { name: 'Loading claims' })).toBeTruthy()
})

test.each([
  [120410, '$1,204.10'],
  [-5258, '-$52.58'],
  [-0, '$0.00'],
  [5, '$0.05'],
  [Number.NaN, '$NaN'],
  [999999999999999, '$9,999,999,999,999.99'],
])('%i cents are shown as %s', (cents, shown) => {
  expect(textOf(<Amount cents={cents} />)).toBe(shown)
})

test('a time is shown in the zone of the practice and exactly on focus', async () => {
  show(<When at="2027-03-01T05:30:00Z" />)
  const time = screen.getByText((text) => text.replace(/\s/g, ' ') === 'Feb 28, 2027, 11:30 PM CST')
  fireEvent.focus(time)
  const exact = await screen.findByRole('tooltip')
  expect(exact.textContent).toContain('Sunday, February 28, 2027')
  expect(exact.textContent).toContain('GMT-06:00, America/Chicago')
})

test('a time in a table is exact in its title', () => {
  show(<When at="2027-03-01T05:30:00Z" plain />)
  expect(screen.getByTitle(/Sunday, February 28, 2027.*GMT-06:00, America\/Chicago/)).toBeTruthy()
})

test('animations stop as soon as the system asks for it', () => {
  let reduced = false
  let tell: () => void = () => undefined
  const asks = vi.spyOn(globalThis, 'matchMedia').mockImplementation(
    (media) =>
      ({
        media,
        get matches() {
          return reduced
        },
        addEventListener: (_type: string, listener: () => void) => (tell = listener),
        removeEventListener: () => undefined,
      }) as unknown as MediaQueryList,
  )
  function Motion() {
    return <output>{String(theme.useToken().token.motion)}</output>
  }
  show(<Motion />)
  expect(screen.getByRole('status').textContent).toBe('true')
  reduced = true
  act(() => {
    tell()
  })
  expect(screen.getByRole('status').textContent).toBe('false')
  expect(asks).toHaveBeenCalledWith('(prefers-reduced-motion: reduce)')
})

test('a day stays the same day in every zone', () => {
  expect(textOf(<When at="2026-11-30" />)).toBe('Nov 30, 2026')
})

test('a time that cannot be read is shown as it came', () => {
  expect(textOf(<When at="yesterday" />)).toBe('yesterday')
})

test.each([
  ['2027-11-07T05:00:00Z', 'Nov 7, 2027, 12:00 AM CDT'],
  ['2027-11-07T06:30:00Z', 'Nov 7, 2027, 01:30 AM CDT'],
  ['2027-11-07T07:30:00Z', 'Nov 7, 2027, 01:30 AM CST'],
])('the day of 25 hours in Chicago: %s is %s', (at, shown) => {
  expect(textOf(<When at={at} />)).toBe(shown)
})

test('an id is short on the page and whole in the copy', async () => {
  const user = userEvent.setup()
  show(<IdText id={LONG_ID} />)
  expect(screen.getByTitle(LONG_ID).textContent).toBe(LONG_ID)
  expect(screen.getByText('019430c2').className).toBe('cb-id-head')
  await user.click(screen.getByRole('button', { name: `Copy ${LONG_ID}` }))
  expect(await navigator.clipboard.readText()).toBe(LONG_ID)
  expect(await screen.findByText('Copied')).toBeTruthy()
})

test('a number that people read stays whole', () => {
  expect(textOf(<IdText id="CB-2026-004112" />)).toContain('CB-2026-004112')
})

test('without the right to copy the whole id is shown', async () => {
  const user = userEvent.setup()
  vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(new DOMException('no', 'NotAllowedError'))
  show(<IdText id={LONG_ID} />)
  await user.click(screen.getByRole('button', { name: `Copy ${LONG_ID}` }))
  expect(await screen.findByText(LONG_ID)).toBeTruthy()
  await act(() => new Promise((done) => setTimeout(done, 2100)))
  expect(screen.getByText(LONG_ID)).toBeTruthy()
})

test('a state that the map does not know is shown as text', () => {
  expect(textOf(<StatusTag state="FROZEN" states={{}} />)).toBe('FROZEN')
})

test('Escape in a confirmation changes nothing', async () => {
  vi.spyOn(globalThis, 'matchMedia').mockReturnValue({ matches: true, addEventListener: vi.fn(), removeEventListener: vi.fn() } as unknown as MediaQueryList)
  const run = vi.fn(() => Promise.resolve())
  show(<ConfirmAction action="Void claim" object="CB-1" effect="This cannot be undone." onConfirm={run} />)
  await userEvent.click(screen.getByRole('button', { name: 'Void claim' }))
  expect(await screen.findByText('Void claim: CB-1')).toBeTruthy()
  await userEvent.keyboard('{Escape}')
  await vi.waitFor(() => {
    expect(screen.queryByRole('dialog')).toBeNull()
  })
  expect(run).not.toHaveBeenCalled()
})

test('a confirmation asks for the reason, shows a refusal and runs once per click', async () => {
  const run = vi.fn<(reason: string) => Promise<void>>().mockRejectedValueOnce(Object.assign(new Error('The claim is paid.'), { traceId: '4bf92f35' })).mockResolvedValue()
  show(<ConfirmAction action="Void claim" object="CB-1" effect="This cannot be undone." askReason onConfirm={run} />)
  await userEvent.click(screen.getByRole('button', { name: 'Void claim' }))
  const confirm = () => screen.getAllByRole<HTMLButtonElement>('button', { name: /Void claim$/ }).at(-1) as HTMLButtonElement
  expect(confirm().disabled).toBe(true)
  await userEvent.type(screen.getByLabelText('Reason, kept with the change'), ' wrong patient ')
  await userEvent.click(confirm())
  expect((await screen.findByRole('alert')).textContent).toBe('The claim is paid.Trace id: 4bf92f35')
  await userEvent.click(confirm())
  expect(run.mock.calls).toEqual([['wrong patient'], ['wrong patient']])
})

const AREAS: Area[] = [
  { label: 'Claims', pages: [{ to: '/claims', label: 'Worklist' }, { to: '/deadlines', label: 'Deadlines' }] },
  { label: 'Money', pages: [{ to: '/deposits', label: 'Deposits' }] },
]

test('the header shows the area of the address and its pages', () => {
  show(<AppFrame areas={AREAS} client="Fjordland Family Clinic">Text</AppFrame>, '/deadlines/CB-1')
  const main = within(screen.getByRole('navigation', { name: 'Main' }))
  expect(main.getByRole('link', { name: 'Claims' }).getAttribute('aria-current')).toBe('true')
  expect(main.getByRole('link', { name: 'Money' }).getAttribute('aria-current')).toBeNull()
  const pages = within(screen.getByRole('navigation', { name: 'Claims' }))
  expect(pages.getByRole('link', { name: 'Deadlines' }).getAttribute('aria-current')).toBe('page')
  expect(pages.getByRole('link', { name: 'Worklist' }).getAttribute('aria-current')).toBeNull()
  expect(screen.queryByRole('link', { name: 'Deposits' })).toBeNull()
  expect(screen.getByText('Fjordland Family Clinic')).toBeTruthy()
})

test('an address outside the menu marks no area', () => {
  show(<AppFrame areas={AREAS}>Text</AppFrame>, '/nowhere')
  expect(screen.getAllByRole('link').filter((link) => link.hasAttribute('aria-current'))).toEqual([])
})

test('the menu of a narrow page lists every page and closes after a choice', async () => {
  show(<AppFrame areas={AREAS}>Text</AppFrame>, '/claims')
  await userEvent.click(screen.getByRole('button', { name: 'Open the menu' }))
  const menu = within(await screen.findByRole('dialog'))
  expect(menu.getAllByRole('link').map(({ textContent }) => textContent)).toEqual(['Worklist', 'Deadlines', 'Deposits'])
  await userEvent.click(menu.getByRole('link', { name: 'Deposits' }))
  await vi.waitFor(() => {
    expect(screen.queryByRole('dialog')).toBeNull()
  })
})
