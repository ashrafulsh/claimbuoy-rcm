import { keepPreviousData } from '@tanstack/react-query'
import { useDeferredValue, useState } from 'react'
import { useListPayers, type PayerPage } from '../../target/generated/billing'
import { Select } from '../ui'

interface PayerChoiceProps {
  id?: string
  value?: string
  placeholder?: string
  known?: { id: string; name: string } | undefined
  onChange?: (payer: string | undefined) => void
}

export function PayerChoice({ id, value, placeholder = 'Every payer', known, onChange }: PayerChoiceProps) {
  const [typed, setTyped] = useState('')
  const q = useDeferredValue(typed.trim())
  const { data, isFetching } = useListPayers<PayerPage, Error>(q ? { q } : {}, { query: { placeholderData: keepPreviousData } })
  const options = data?.items.map((payer) => ({ value: payer.id, label: `${payer.name} (${payer.electronicId})` })) ?? []
  const other = known && known.id === value && !options.some((option) => option.value === value) ? [{ value: known.id, label: known.name }] : []
  return (
    <Select
      id={id}
      allowClear
      showSearch
      filterOption={false}
      placeholder={placeholder}
      notFoundContent={isFetching ? 'Searching' : 'No payer found'}
      value={value}
      options={[...other, ...options]}
      onSearch={setTyped}
      onChange={(chosen: string | undefined) => onChange?.(chosen)}
    />
  )
}
