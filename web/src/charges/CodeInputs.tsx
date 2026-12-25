import { keepPreviousData } from '@tanstack/react-query'
import { useState } from 'react'
import { useFindCodes, useListOftenUsedCodes, type CodeKind, type CodeList, type OftenUsedCodes } from '../../target/generated/billing'
import { SearchInput, Select, useSettled } from '../ui'

function useCodes(kind: CodeKind, typed: string, day: string) {
  const q = useSettled(typed.trim(), 200)
  const { data, isFetching } = useFindCodes<CodeList, Error>({ kind, q, ...(day ? { day } : {}) }, { query: { enabled: q !== '', placeholderData: keepPreviousData } })
  return { isFetching, options: (q ? (data?.items ?? []) : []).map(({ code, description }) => ({ value: code, label: `${code}  ${description}` })) }
}

interface ProcedureInputProps {
  id?: string
  value?: string
  day: string
  providerId: string
  onChange?: (code: string) => void
}

export function ProcedureInput({ id, value = '', day, providerId, onChange }: ProcedureInputProps) {
  const { options } = useCodes('PROCEDURE', value, day)
  const { data } = useListOftenUsedCodes<OftenUsedCodes, Error>({ providerId }, { query: { enabled: providerId !== '', staleTime: 60_000 } })
  const often = (data?.items ?? []).map(({ code, description }) => ({ value: code, label: `${code}  ${description} (used often)` }))
  return <SearchInput {...(id ? { id } : {})} value={value} maxLength={60} suggestions={value.trim() ? options : often} {...(onChange ? { onChange } : {})} />
}

interface DiagnosesInputProps {
  id?: string
  value?: string[]
  day: string
  onChange?: (codes: string[]) => void
}

export function DiagnosesInput({ id, value = [], day, onChange }: DiagnosesInputProps) {
  const [typed, setTyped] = useState('')
  const { options, isFetching } = useCodes('DIAGNOSIS', typed, day)
  return (
    <Select
      id={id}
      mode="multiple"
      showSearch
      filterOption={false}
      maxCount={12}
      value={value}
      options={options}
      optionLabelProp="value"
      labelRender={({ value: code }) => `${String(value.indexOf(String(code)) + 1)}  ${String(code)}`}
      placeholder="Type a code or a word"
      notFoundContent={typed.trim() === '' ? 'Type a code or a word' : isFetching ? 'Searching' : 'No diagnosis found on this date'}
      onSearch={setTyped}
      onChange={(codes: string[]) => {
        setTyped('')
        onChange?.(codes)
      }}
    />
  )
}
