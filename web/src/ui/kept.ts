import { useState } from 'react'
import { useSettings } from './settings'

function read(place: string): string[] {
  try {
    const kept: unknown = JSON.parse(localStorage.getItem(place) ?? '[]')
    return Array.isArray(kept) ? kept.filter((name) => typeof name === 'string') : []
  } catch {
    return []
  }
}

function keep(place: string, choice: string[]) {
  try {
    localStorage.setItem(place, JSON.stringify(choice))
  } catch {
    return
  }
}

export function useKept(kind: string, table?: string) {
  const { user } = useSettings()
  const place = ['cb', kind, user, ...(table ? [table] : [])].join('.')
  const [kept, setKept] = useState(() => ({ place, choice: read(place) }))
  if (kept.place !== place) setKept({ place, choice: read(place) })
  return [
    kept.choice,
    (next: string[]) => {
      setKept({ place, choice: next })
      keep(place, next)
    },
  ] as const
}
