import { createContext, use, useSyncExternalStore } from 'react'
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

export class KeptChoices {
  readonly #choices = new Map<string, string[]>()
  readonly #watchers = new Set<() => void>()

  watch = (tell: () => void) => {
    this.#watchers.add(tell)
    return () => {
      this.#watchers.delete(tell)
    }
  }

  of(place: string) {
    const known = this.#choices.get(place)
    if (known) return known
    const choice = read(place)
    this.#choices.set(place, choice)
    return choice
  }

  change(place: string, choice: string[]) {
    this.#choices.set(place, choice)
    keep(place, choice)
    this.#watchers.forEach((tell) => {
      tell()
    })
  }
}

export const KeptContext = createContext(new KeptChoices())

export function useKept(kind: string, table?: string) {
  const { user } = useSettings()
  const choices = use(KeptContext)
  const place = ['cb', kind, user, ...(table ? [table] : [])].join('.')
  const choice = useSyncExternalStore(choices.watch, () => choices.of(place))
  return [
    choice,
    (next: string[]) => {
      choices.change(place, next)
    },
  ] as const
}
