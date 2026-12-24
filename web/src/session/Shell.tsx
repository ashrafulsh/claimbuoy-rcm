import { useMutation } from '@tanstack/react-query'
import { Navigate, Outlet, useLocation } from 'react-router'
import { useGetMe, type Me } from '../../target/generated/billing'
import { request, RequestFailed } from '../api/request'
import { AppFrame, Button, ForUser, StateView } from '../ui'
import { AREAS } from './areas'
import { leaveTo } from './leave'
import { PracticeSwitch } from './PracticeSwitch'
import { SessionContext } from './session'

const SIGN_IN_FIRST = 401

function Account({ name }: { name: string }) {
  const { mutate, isPending, error } = useMutation({
    mutationFn: () => request('/auth/logout', { method: 'POST' }),
    onSuccess: () => {
      leaveTo('/signin?reason=signed-out')
    },
  })
  return (
    <div className="cb-account">
      {error ? (
        <span role="alert" className="cb-danger">
          Not signed out. {error.message}
        </span>
      ) : (
        <span className="cb-wide-only">{name}</span>
      )}
      <Button
        type="text"
        loading={isPending}
        onClick={() => {
          mutate()
        }}
      >
        Sign out
      </Button>
    </div>
  )
}

export function Shell() {
  const { data: me, error, isPending, refetch } = useGetMe<Me, Error>()
  const { pathname, search } = useLocation()
  if (error instanceof RequestFailed && error.status === SIGN_IN_FIRST) {
    return <Navigate to={`/signin?return=${encodeURIComponent(pathname + search)}`} replace />
  }
  if (isPending) return <StateView kind="loading" label="Loading the page" />
  if (!me) {
    return (
      <AppFrame areas={[]} account={<Account name="" />}>
        <StateView kind="error" title="ClaimBuoy could not be opened" failure={error} onRetry={refetch} />
      </AppFrame>
    )
  }
  const areas = AREAS.map(({ label, pages }) => ({ label, pages: pages.filter(({ permission }) => me.permissions.includes(permission)) }))
  return (
    <SessionContext value={me}>
      <ForUser user={me.id}>
        <AppFrame areas={areas.filter(({ pages }) => pages.length > 0)} client={me.tenant ? <PracticeSwitch /> : undefined} account={<Account name={me.name} />}>
          <Outlet />
        </AppFrame>
      </ForUser>
    </SessionContext>
  )
}
