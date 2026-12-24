import { Navigate, Outlet } from 'react-router'
import { PageHeader } from '../ui'
import { AREAS } from './areas'
import { useSession } from './session'

export function StartPage() {
  const { may } = useSession()
  const first = AREAS.flatMap(({ pages }) => pages).find(({ permission }) => may(permission))
  return <Navigate to={first?.to ?? '/no-access'} replace />
}

export function OnlyWith({ permission }: { permission: string }) {
  return useSession().may(permission) ? <Outlet /> : <Navigate to={`/no-access?permission=${permission}`} replace />
}

export function EntryNotFound({ what, list }: { what: string; list: string }) {
  return (
    <>
      <PageHeader title="Not found" />
      <p>
        This {what} does not exist, or it is not open to you. Pick one from {list}.
      </p>
    </>
  )
}
