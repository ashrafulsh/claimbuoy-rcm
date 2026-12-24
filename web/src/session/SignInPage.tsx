import { useEffect } from 'react'
import { useSearchParams } from 'react-router'
import { AppFrame, Button, PageHeader, StateView } from '../ui'
import { leaveTo } from './leave'

const REASONS = new Map(Object.entries({
  'signed-out': { title: 'You are signed out', text: 'Sign in again to go on working.' },
  failed: { title: 'The sign-in was not finished', text: 'It may have taken too long, or it was started in another window. Start it again.' },
  limited: { title: 'Too many sign-ins from this network', text: 'Wait a minute, then sign in.' },
  unavailable: { title: 'The sign-in service does not answer', text: 'Try again in a moment. If it stays, tell your administrator.' },
  sessions: { title: 'ClaimBuoy cannot keep you signed in right now', text: 'Try again in a moment. If it stays, tell your administrator.' },
}))

export function SignInPage() {
  const [params] = useSearchParams()
  const reason = params.get('reason')
  const wanted = params.get('return')
  const start = wanted ? `/auth/login?return=${encodeURIComponent(wanted)}` : '/auth/login'
  useEffect(() => {
    if (!reason) leaveTo(start)
  }, [reason, start])
  if (!reason) return <StateView kind="loading" label="Opening the sign-in" />
  const { title, text } = REASONS.get(reason) ?? { title: 'Sign in to ClaimBuoy', text: 'Your administrator gives you a user name.' }
  return (
    <AppFrame areas={[]}>
      <PageHeader title={title}>
        <p>{text}</p>
      </PageHeader>
      <Button type="primary" href={start}>
        Sign in
      </Button>
    </AppFrame>
  )
}
