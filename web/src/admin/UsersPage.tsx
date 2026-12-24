import { useListUsers, type User, type UserPage } from '../../target/generated/billing'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, PageHeader, useAddress, type Column, type StateMap } from '../ui'
import { practicesOf } from './PracticeChoice'
import { roleNames } from './roles'

export const USER_STATES: StateMap = {
  ACTIVE: { word: 'active', tone: 'good' },
  DEACTIVATED: { word: 'deactivated', tone: 'quiet' },
}

export function UsersPage() {
  const { me, may } = useSession()
  const cursor = useAddress().read('cursor')
  const { data, error, isPending, dataUpdatedAt, refetch } = useListUsers<UserPage, Error>(cursor ? { cursor } : {})
  const columns: Column<User>[] = [
    { name: 'name', title: 'Name', type: 'text', width: 220, value: ({ name }) => name, to: ({ id }) => `/admin/users/${id}` },
    { name: 'username', title: 'User name', type: 'text', width: 160, value: ({ username }) => username },
    { name: 'roles', title: 'Roles', type: 'text', value: ({ roles }) => roleNames(roles) },
    {
      name: 'practices',
      title: 'Practices',
      type: 'text',
      width: 200,
      value: (user) => practicesOf(user, me, ({ code }) => code),
    },
    { name: 'state', title: 'State', type: 'state', value: ({ status }) => status, states: USER_STATES },
  ]
  return (
    <>
      <PageHeader title="Users" action={may('user.write') ? <ButtonLink to="/admin/users/new">Add user</ButtonLink> : undefined}>
        <span>Who works here, in which roles and for which practices.</span>
      </PageHeader>
      <DataTable
        name="users"
        label="Users"
        answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
        next={data?.next}
        columns={columns}
        rowId={({ id }) => id}
        empty={{ title: 'Nobody works here yet' }}
      />
    </>
  )
}
