import { AutoComplete } from 'antd'
import { useRef } from 'react'

export interface Suggestion {
  value: string
  label: string
}

interface SearchInputProps {
  id?: string
  value?: string
  maxLength?: number
  suggestions: Suggestion[]
  onChange?: (value: string) => void
}

export function SearchInput({ id, value, maxLength, suggestions, onChange }: SearchInputProps) {
  const chosen = useRef(false)
  return (
    <div
      data-enter-goes-on
      onKeyDown={(event) => {
        if (event.key === 'Enter' && chosen.current) event.stopPropagation()
        chosen.current = false
      }}
    >
      <AutoComplete
        id={id}
        value={value ?? ''}
        options={suggestions}
        defaultActiveFirstOption={false}
        popupMatchSelectWidth={360}
        onChange={(typed: string) => onChange?.(maxLength ? typed.slice(0, maxLength) : typed)}
        onSelect={(picked: string) => {
          chosen.current = picked.toUpperCase() !== value?.trim().toUpperCase()
        }}
        onInputKeyDown={() => {
          chosen.current = false
        }}
      />
    </div>
  )
}
