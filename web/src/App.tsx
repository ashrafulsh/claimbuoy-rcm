import { QueryCache, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { useState } from 'react'
import { RouterProvider, useRouteError, type createBrowserRouter, type RouteObject } from 'react-router'
import { RequestFailed } from './api/request'
import { getGetMeQueryKey } from '../target/generated/billing'
import { OnlyWith, StartPage } from './session/access'
import { NoAccessPage } from './session/NoAccessPage'
import { Shell } from './session/Shell'
import { SignInPage } from './session/SignInPage'
import { asFailure, PageHeader, StateView, UiProvider } from './ui'

const gallery: RouteObject[] =
  import.meta.env.MODE === 'production' ? [] : [{ path: '/dev/ui/:part?', lazy: async () => ({ Component: (await import('./gallery/Gallery')).Gallery }) }]

function PageFault() {
  return (
    <StateView
      kind="error"
      title="This page could not be shown"
      failure={asFailure(useRouteError())}
      onRetry={() => {
        location.reload()
      }}
    />
  )
}

function PageNotFound() {
  return (
    <>
      <PageHeader title="Page not found" />
      <p>Check the address, or pick a page from the menu.</p>
    </>
  )
}

const loading = () => <StateView kind="loading" label="Loading the page" />

export const routes: RouteObject[] = [
  ...gallery,
  { path: '/signin', element: <SignInPage /> },
  {
    element: <Shell />,
    HydrateFallback: loading,
    children: [
      {
        ErrorBoundary: PageFault,
        children: [
          { path: '/', element: <StartPage /> },
          { path: '/no-access', element: <NoAccessPage /> },
          {
            element: <OnlyWith permission="platform.queue.read" />,
            children: [
              { path: '/system-check', lazy: async () => ({ Component: (await import('./system-check/SystemCheckPage')).SystemCheckPage }) },
              { path: '/platform/dead-letters', lazy: async () => ({ Component: (await import('./platform/DeadLettersPage')).DeadLettersPage }) },
            ],
          },
          {
            element: <OnlyWith permission="user.read" />,
            children: [{ path: '/admin/users', lazy: async () => ({ Component: (await import('./admin/UsersPage')).UsersPage }) }],
          },
          {
            element: <OnlyWith permission="user.write" />,
            children: [{ path: '/admin/users/new', lazy: async () => ({ Component: (await import('./admin/NewUserPage')).NewUserPage }) }],
          },
          { path: '/admin/users/:id', lazy: async () => ({ Component: (await import('./admin/UserPage')).UserPage }) },
          {
            element: <OnlyWith permission="practice.read" />,
            children: [{ path: '/admin/practices', lazy: async () => ({ Component: (await import('./admin/PracticesPage')).PracticesPage }) }],
          },
          {
            element: <OnlyWith permission="practice.write" />,
            children: [{ path: '/admin/practices/new', lazy: async () => ({ Component: (await import('./admin/NewPracticePage')).NewPracticePage }) }],
          },
          { path: '/admin/practices/:id', lazy: async () => ({ Component: (await import('./admin/PracticePage')).PracticePage }) },
          { path: '*', element: <PageNotFound /> },
        ],
      },
    ],
  },
]

const TRIES = 2
const TOO_MANY_REQUESTS = 429

export function askAgain(tries: number, failure: Error) {
  const refused = failure instanceof RequestFailed && failure.status !== undefined && failure.status < 500 && failure.status !== TOO_MANY_REQUESTS
  return !refused && tries < TRIES
}

const SIGN_IN_FIRST = 401

function newClient() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: askAgain, staleTime: 5_000 } },
    queryCache: new QueryCache({
      onError: (failure, { queryKey }) => {
        const signedOut = failure instanceof RequestFailed && failure.status === SIGN_IN_FIRST
        if (signedOut && queryKey[0] !== getGetMeQueryKey()[0]) void client.invalidateQueries({ queryKey: getGetMeQueryKey() })
      },
    }),
  })
  return client
}

export function App({ router }: { router: ReturnType<typeof createBrowserRouter> }) {
  const [client] = useState(newClient)
  return (
    <QueryClientProvider client={client}>
      <UiProvider>
        <RouterProvider router={router} />
      </UiProvider>
    </QueryClientProvider>
  )
}
