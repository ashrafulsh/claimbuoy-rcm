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

function keep(place: string, hidden: string[]) {
  try {
    localStorage.setItem(place, JSON.stringify(hidden))
  } catch {
    return
  }
}

export function useHiddenColumns(table: string) {
  const place = `cb.hidden.${useSettings().user}.${table}`
  const [kept, setKept] = useState(() => ({ place, hidden: read(place) }))
  if (kept.place !== place) setKept({ place, hidden: read(place) })
  return [
    kept.hidden,
    (next: string[]) => {
      setKept({ place, hidden: next })
      keep(place, next)
    },
  ] as const
}
