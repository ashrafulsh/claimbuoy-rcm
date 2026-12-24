import { useSearchParams } from 'react-router'
import { PageHeader, StateView } from '../ui'

export function NoAccessPage() {
  const permission = useSearchParams()[0].get('permission')
  if (permission) {
    return (
      <>
        <PageHeader title="No access" />
        <StateView kind="forbidden" permission={permission} />
      </>
    )
  }
  return (
    <>
      <PageHeader title="Nothing to do here yet" />
      <p>No page is open to your roles. An administrator of your company can change your roles.</p>
    </>
  )
}
