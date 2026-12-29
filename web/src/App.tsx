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
            element: <OnlyWith permission="patient.read" />,
            children: [
              { path: '/patients', lazy: async () => ({ Component: (await import('./patients/PatientsPage')).PatientsPage }) },
              { path: '/patients/:id', lazy: async () => ({ Component: (await import('./patients/PatientPage')).PatientPage }) },
              { path: '/patients/:id/coverages/:coverageId', lazy: async () => ({ Component: (await import('./patients/CoveragePage')).CoveragePage }) },
            ],
          },
          {
            element: <OnlyWith permission="patient.write" />,
            children: [{ path: '/patients/new', lazy: async () => ({ Component: (await import('./patients/NewPatientPage')).NewPatientPage }) }],
          },
          {
            element: <OnlyWith permission="coverage.write" />,
            children: [{ path: '/patients/:id/coverages/new', lazy: async () => ({ Component: (await import('./patients/NewCoveragePage')).NewCoveragePage }) }],
          },
          {
            element: <OnlyWith permission="eligibility.read" />,
            children: [{ path: '/eligibility', lazy: async () => ({ Component: (await import('./eligibility/EligibilityPage')).EligibilityPage }) }],
          },
          {
            element: <OnlyWith permission="eligibility.write" />,
            children: [{ path: '/eligibility/load', lazy: async () => ({ Component: (await import('./eligibility/LoadVisitsPage')).LoadVisitsPage }) }],
          },
          {
            element: <OnlyWith permission="priorauth.read" />,
            children: [
              { path: '/prior-auths', lazy: async () => ({ Component: (await import('./authorizations/PriorAuthsPage')).PriorAuthsPage }) },
              { path: '/prior-auths/:id', lazy: async () => ({ Component: (await import('./authorizations/PriorAuthPage')).PriorAuthPage }) },
            ],
          },
          {
            element: <OnlyWith permission="priorauth.write" />,
            children: [{ path: '/patients/:id/prior-auths/new', lazy: async () => ({ Component: (await import('./authorizations/NewPriorAuthPage')).NewPriorAuthPage }) }],
          },
          {
            element: <OnlyWith permission="encounter.read" />,
            children: [
              { path: '/encounters', lazy: async () => ({ Component: (await import('./charges/EncountersPage')).EncountersPage }) },
              { path: '/encounters/:id', lazy: async () => ({ Component: (await import('./charges/EncounterPage')).EncounterPage }) },
            ],
          },
          {
            element: <OnlyWith permission="encounter.write" />,
            children: [
              { path: '/encounters/load', lazy: async () => ({ Component: (await import('./charges/LoadVisitsPage')).LoadVisitsPage }) },
              { path: '/patients/:id/encounters/new', lazy: async () => ({ Component: (await import('./charges/NewEncounterPage')).NewEncounterPage }) },
            ],
          },
          {
            element: <OnlyWith permission="scrub.finding.read" />,
            children: [{ path: '/scrub', lazy: async () => ({ Component: (await import('./charges/ScrubPage')).ScrubPage }) }],
          },
          {
            element: <OnlyWith permission="claim.read" />,
            children: [
              { path: '/claims', lazy: async () => ({ Component: (await import('./claims/ClaimsPage')).ClaimsPage }) },
              { path: '/claims/:id', lazy: async () => ({ Component: (await import('./claims/ClaimPage')).ClaimPage }) },
              { path: '/claims/batches/:id', lazy: async () => ({ Component: (await import('./claims/BatchPage')).BatchPage }) },
            ],
          },
          {
            element: <OnlyWith permission="posting.read" />,
            children: [
              { path: '/ledger/entries', lazy: async () => ({ Component: (await import('./ledger/EntriesPage')).EntriesPage }) },
              { path: '/posting/exceptions', lazy: async () => ({ Component: (await import('./postings/ExceptionsPage')).ExceptionsPage }) },
              { path: '/posting/exceptions/:id', lazy: async () => ({ Component: (await import('./postings/ExceptionPage')).ExceptionPage }) },
              { path: '/posting/deposits', lazy: async () => ({ Component: (await import('./postings/DepositsPage')).DepositsPage }) },
              { path: '/posting/provider-level', lazy: async () => ({ Component: (await import('./postings/ProviderLevelPage')).ProviderLevelPage }) },
              { path: '/posting/tasks', lazy: async () => ({ Component: (await import('./postings/TasksPage')).TasksPage }) },
              { path: '/ledger/entries/:id', lazy: async () => ({ Component: (await import('./ledger/EntryPage')).EntryPage }) },
            ],
          },
          {
            element: <OnlyWith permission="posting.write" />,
            children: [
              { path: '/posting/deposits/new', lazy: async () => ({ Component: (await import('./postings/NewDepositPage')).NewDepositPage }) },
              { path: '/posting/deposits/load', lazy: async () => ({ Component: (await import('./postings/LoadDepositsPage')).LoadDepositsPage }) },
            ],
          },
          {
            element: <OnlyWith permission="unpost.read" />,
            children: [{ path: '/approvals', lazy: async () => ({ Component: (await import('./postings/ApprovalsPage')).ApprovalsPage }) }],
          },
          {
            element: <OnlyWith permission="period.read" />,
            children: [{ path: '/ledger/periods', lazy: async () => ({ Component: (await import('./ledger/PeriodsPage')).PeriodsPage }) }],
          },
          {
            element: <OnlyWith permission="scrub.rule.read" />,
            children: [
              { path: '/setup/rules', lazy: async () => ({ Component: (await import('./setup/RuleSetsPage')).RuleSetsPage }) },
              { path: '/setup/rules/:id', lazy: async () => ({ Component: (await import('./setup/RuleSetPage')).RuleSetPage }) },
              { path: '/setup/rules/:id/:code', lazy: async () => ({ Component: (await import('./setup/ClaimRulePage')).ClaimRulePage }) },
            ],
          },
          {
            element: <OnlyWith permission="scrub.rule.write" />,
            children: [{ path: '/setup/rules/:id/new', lazy: async () => ({ Component: (await import('./setup/ClaimRulePage')).ClaimRulePage }) }],
          },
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
          {
            element: <OnlyWith permission="reference.read" />,
            children: [
              { path: '/setup/providers', lazy: async () => ({ Component: (await import('./setup/ProvidersPage')).ProvidersPage }) },
              { path: '/setup/providers/:id', lazy: async () => ({ Component: (await import('./setup/ProviderPage')).ProviderPage }) },
              { path: '/setup/payers', lazy: async () => ({ Component: (await import('./setup/PayersPage')).PayersPage }) },
              { path: '/setup/payers/:id', lazy: async () => ({ Component: (await import('./setup/PayerPage')).PayerPage }) },
              { path: '/setup/payers/:id/rules/:ruleId', lazy: async () => ({ Component: (await import('./setup/RulePage')).RulePage }) },
              { path: '/setup/codes', lazy: async () => ({ Component: (await import('./setup/CodeSetsPage')).CodeSetsPage }) },
              { path: '/setup/codes/:id', lazy: async () => ({ Component: (await import('./setup/CodeSetPage')).CodeSetPage }) },
              { path: '/setup/adjustment-roles', lazy: async () => ({ Component: (await import('./setup/AdjustmentRolesPage')).AdjustmentRolesPage }) },
            ],
          },
          {
            element: <OnlyWith permission="reference.write" />,
            children: [
              { path: '/setup/providers/new', lazy: async () => ({ Component: (await import('./setup/NewProviderPage')).NewProviderPage }) },
              { path: '/setup/payers/new', lazy: async () => ({ Component: (await import('./setup/NewPayerPage')).NewPayerPage }) },
              { path: '/setup/payers/:id/rules/new', lazy: async () => ({ Component: (await import('./setup/NewRulePage')).NewRulePage }) },
              { path: '/setup/codes/new', lazy: async () => ({ Component: (await import('./setup/NewCodeSetPage')).NewCodeSetPage }) },
              { path: '/setup/adjustment-roles/new', lazy: async () => ({ Component: (await import('./setup/NewAdjustmentRolePage')).NewAdjustmentRolePage }) },
            ],
          },
          {
            element: <OnlyWith permission="contract.read" />,
            children: [
              { path: '/setup/contracts', lazy: async () => ({ Component: (await import('./setup/ContractsPage')).ContractsPage }) },
              { path: '/setup/contracts/:id', lazy: async () => ({ Component: (await import('./setup/ContractPage')).ContractPage }) },
              { path: '/setup/contracts/:id/try', lazy: async () => ({ Component: (await import('./setup/TryPricePage')).TryPricePage }) },
            ],
          },
          {
            element: <OnlyWith permission="contract.write" />,
            children: [
              { path: '/setup/contracts/new', lazy: async () => ({ Component: (await import('./setup/NewContractPage')).NewContractPage }) },
            ],
          },
          {
            element: <OnlyWith permission="feeschedule.read" />,
            children: [
              { path: '/setup/fee-schedules', lazy: async () => ({ Component: (await import('./setup/FeeSchedulesPage')).FeeSchedulesPage }) },
              { path: '/setup/fee-schedules/:id', lazy: async () => ({ Component: (await import('./setup/FeeSchedulePage')).FeeSchedulePage }) },
            ],
          },
          {
            element: <OnlyWith permission="feeschedule.write" />,
            children: [
              { path: '/setup/fee-schedules/new', lazy: async () => ({ Component: (await import('./setup/NewFeeSchedulePage')).NewFeeSchedulePage }) },
            ],
          },
          {
            element: <OnlyWith permission="remittance.read" />,
            children: [
              { path: '/remits', lazy: async () => ({ Component: (await import('./remits/RemitsPage')).RemitsPage }) },
              { path: '/remits/:id', lazy: async () => ({ Component: (await import('./remits/RemitPage')).RemitPage }) },
            ],
          },
          {
            element: <OnlyWith permission="edi.file.read" />,
            children: [
              { path: '/edi/files', lazy: async () => ({ Component: (await import('./edi/FilesPage')).FilesPage }) },
              { path: '/edi/files/:id', lazy: async () => ({ Component: (await import('./edi/FilePage')).FilePage }) },
            ],
          },
          {
            element: <OnlyWith permission="edi.file.write" />,
            children: [{ path: '/edi/files/new', lazy: async () => ({ Component: (await import('./edi/NewFilePage')).NewFilePage }) }],
          },
          {
            element: <OnlyWith permission="edi.partner.read" />,
            children: [
              { path: '/setup/partners', lazy: async () => ({ Component: (await import('./edi/PartnersPage')).PartnersPage }) },
              { path: '/setup/partners/:id', lazy: async () => ({ Component: (await import('./edi/PartnerPage')).PartnerPage }) },
            ],
          },
          {
            element: <OnlyWith permission="edi.partner.write" />,
            children: [{ path: '/setup/partners/new', lazy: async () => ({ Component: (await import('./edi/NewPartnerPage')).NewPartnerPage }) }],
          },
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
