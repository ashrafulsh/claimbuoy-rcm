import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { act, cleanup, fireEvent, screen } from '@testing-library/react'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { FilterBar, type Filter } from './FilterBar'
import { useAddress } from './address'
import { show } from './testing'

const FILTERS: Filter[] = [
  { type: 'search', name: 'q', label: 'Patient' },
  { type: 'choice', name: 'state', label: 'State', options: [{ value: 'open', label: 'open' }] },
]

const waiting = new Map<string, (rows: string) => void>()
const asked: string[] = []
const stopped: string[] = []

function Page() {
  const search = useAddress().read('q') ?? ''
  const { data } = useQuery({
    queryKey: ['claims', search],
    queryFn: ({ signal }) => {
      asked.push(search)
      return new Promise<string>((resolve, reject) => {
        waiting.set(search, resolve)
        signal.addEventListener('abort', () => {
          stopped.push(search)
          reject(new DOMException('stopped', 'AbortError'))
        })
      })
    },
  })
  return (
    <>
      <FilterBar filters={FILTERS} />
      <output>{data}</output>
    </>
  )
}

function page() {
  return (
    <QueryClientProvider client={new QueryClient()}>
      <Page />
    </QueryClientProvider>
  )
}

function type(text: string) {
  fireEvent.change(screen.getByLabelText('Patient'), { target: { value: text } })
}

function pass(millis: number) {
  return act(() => vi.advanceTimersByTimeAsync(millis))
}

async function answer(search: string, rows: string) {
  waiting.get(search)?.(rows)
  await pass(0)
}

beforeEach(() => {
  vi.useFakeTimers()
  asked.length = 0
  stopped.length = 0
  waiting.clear()
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

test('ten keys typed quickly ask the server once', async () => {
  const { address } = show(page(), '/?cursor=x')
  for (let length = 1; length <= 10; length++) {
    type('achterberg'.slice(0, length))
    act(() => {
      vi.advanceTimersByTime(50)
    })
  }
  expect(asked).toEqual([''])
  await pass(300)
  expect(asked).toEqual(['', 'achterberg'])
  expect(address()).toBe('?q=achterberg')
})

test('a slow older answer never replaces a newer one', async () => {
  show(page())
  type('a')
  await pass(300)
  type('ach')
  await pass(300)
  expect(stopped).toEqual(['', 'a'])
  await answer('ach', 'rows of ach')
  await answer('a', 'rows of a')
  expect(screen.getByRole('status').textContent).toBe('rows of ach')
})

test('clearing the filters also drops a search that was not sent yet', async () => {
  const { address } = show(page(), '/?state=open')
  type('ach')
  fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }))
  await pass(1000)
  expect(address()).toBe('')
  expect(screen.getByLabelText<HTMLInputElement>('Patient').value).toBe('')
  expect(document.activeElement).toBe(screen.getByLabelText('Patient'))
})

test('the field follows the address when somebody goes back or clears it', async () => {
  const { address, back } = show(page(), '/?q=rosa&state=open')
  expect(screen.getByLabelText<HTMLInputElement>('Patient').value).toBe('rosa')
  fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }))
  await pass(0)
  expect(address()).toBe('')
  expect(screen.getByLabelText<HTMLInputElement>('Patient').value).toBe('')
  await act(back)
  expect(address()).toBe('?q=rosa&state=open')
  expect(screen.getByLabelText<HTMLInputElement>('Patient').value).toBe('rosa')
})
