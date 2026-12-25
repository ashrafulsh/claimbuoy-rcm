import { useState } from 'react'
import { Select, useAddress } from '../ui'
import { usePracticeInView } from './PracticeSwitch'
import { useSession } from './session'

export function useClientOfPage() {
  const { me } = useSession()
  const { inView } = usePracticeInView()
  const cursor = useAddress().read('cursor') ?? undefined
  const [other, setOther] = useState<string>()
  const practice = inView ?? me.practices.find(({ id }) => id === other) ?? me.practices[0]
  const [mark, setMark] = useState({ cursor, of: practice?.id })
  if (mark.cursor !== cursor) setMark({ cursor, of: practice?.id })
  return {
    practice,
    cursor: cursor && mark.of === practice?.id ? { cursor } : {},
    choices: inView || me.practices.length < 2 ? [] : me.practices,
    choose: setOther,
  }
}

interface ClientChoiceProps {
  id: string
  client: ReturnType<typeof useClientOfPage>
  onChange: () => void
}

export function ClientChoice({ id, client: { practice, choices, choose }, onChange }: ClientChoiceProps) {
  if (choices.length === 0) return null
  return (
    <div className="cb-field">
      <label htmlFor={id}>Client</label>
      <Select
        id={id}
        value={practice?.id ?? ''}
        options={choices.map(({ id: value, code, name }) => ({ value, label: `${name} (${code})` }))}
        onChange={(chosen: string) => {
          choose(chosen)
          onChange()
        }}
      />
    </div>
  )
}
