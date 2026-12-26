import { cleanup, fireEvent, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, test, vi } from 'vitest'
import { MultiSelect } from './index'
import { show } from './testing'

afterEach(cleanup)

test('Tab after Enter keeps what was chosen and goes to the next field', async () => {
  const changed = vi.fn()
  show(
      <MultiSelect
        aria-label="Payers"
        optionFilterProp="label"
        options={[
          { value: 'A', label: 'First payer' },
          { value: 'B', label: 'Second payer' },
        ]}
        onChange={changed}
      />
  )
  const payers = screen.getByRole('combobox', { name: 'Payers' })
  await userEvent.click(payers)
  await userEvent.keyboard('Second')
  fireEvent.keyDown(payers, { key: 'Enter', keyCode: 13 })
  fireEvent.keyUp(payers, { key: 'Enter', keyCode: 13 })
  expect(changed.mock.calls.map(([all]) => all as string[])).toEqual([['B']])
  expect(fireEvent.keyDown(payers, { key: 'Tab', keyCode: 9 })).toBe(true)
  expect(changed).toHaveBeenCalledTimes(1)
})
