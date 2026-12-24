import { createContext, use } from 'react'
import type { Me } from '../../target/generated/billing'

export const SessionContext = createContext<Me | undefined>(undefined)

export function useSession() {
  const me = use(SessionContext)
  if (!me) throw new Error('This part needs a signed-in person.')
  return { me, may: (permission: string) => me.permissions.includes(permission) }
}
