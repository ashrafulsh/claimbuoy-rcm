import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { ConfigProvider } from 'antd'
import { useState } from 'react'
import { Navigate, RouterProvider, type createBrowserRouter, type RouteObject } from 'react-router'
import { PlainPage, Shell } from './shell/Shell'
import { SystemCheckPage } from './system-check/SystemCheckPage'

export const routes: RouteObject[] = [
  {
    element: <Shell />,
    children: [
      { path: '/', element: <Navigate to="/system-check" replace /> },
      { path: '/system-check', element: <SystemCheckPage /> },
      { path: '*', element: <PlainPage title="Page not found" text="Check the address, or pick a page from the menu." /> },
    ],
  },
]

const GROUND = '#f3f7f7'
const COLOURS = {
  colorPrimary: '#0b5d6b',
  colorPrimaryBg: GROUND,
  colorInfo: '#0b5d6b',
  colorInfoBg: GROUND,
  colorLink: '#0b5d6b',
  colorSuccess: '#1f6b45',
  colorSuccessBg: GROUND,
  colorError: '#b3261e',
  colorErrorBg: GROUND,
}

export function App({ router }: { router: ReturnType<typeof createBrowserRouter> }) {
  const [client] = useState(() => new QueryClient())
  return (
    <QueryClientProvider client={client}>
      <ConfigProvider theme={{ token: COLOURS }}>
        <RouterProvider router={router} />
      </ConfigProvider>
    </QueryClientProvider>
  )
}
