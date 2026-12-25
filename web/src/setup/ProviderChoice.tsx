import { keepPreviousData } from '@tanstack/react-query'
import { useDeferredValue, useState } from 'react'
import { useListProviders, type ProviderPage } from '../../target/generated/billing'
import { Select } from '../ui'

interface ProviderChoiceProps {
  id?: string
  value?: string
  practiceId: string
  onChange?: (provider: string | undefined) => void
}

export function ProviderChoice({ id, value, practiceId, onChange }: ProviderChoiceProps) {
  const [typed, setTyped] = useState('')
  const [picked, setPicked] = useState<{ value: string; label: string }>()
  const q = useDeferredValue(typed.trim())
  const { data, isFetching } = useListProviders<ProviderPage, Error>({ practiceId, ...(q ? { q } : {}) }, { query: { placeholderData: keepPreviousData } })
  const options = data?.items.filter(({ status }) => status === 'ACTIVE').map((one) => ({ value: one.id, label: `${one.lastName}, ${one.firstName} (${one.npi})` })) ?? []
  const other = picked && picked.value === value && !options.some((option) => option.value === value) ? [picked] : []
  return (
    <Select
      id={id}
      allowClear
      showSearch
      filterOption={false}
      placeholder="Pick a provider"
      notFoundContent={isFetching ? 'Searching' : 'No provider found'}
      value={value}
      options={[...other, ...options]}
      onSearch={setTyped}
      onChange={(chosen: string | undefined) => {
        setPicked(options.find((option) => option.value === chosen))
        onChange?.(chosen)
      }}
    />
  )
}
