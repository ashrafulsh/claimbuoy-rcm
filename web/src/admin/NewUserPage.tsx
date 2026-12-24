import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { addUser, getListUsersQueryKey, useListRoles, type NewUser, type Role, type RoleBook, type UserPractices } from '../../target/generated/billing'
import { useSession } from '../session/session'
import { FormField, FormPage, Input, PageHeader, StateView } from '../ui'
import { filled, matches } from './fields'
import { NO_PRACTICES, PracticeChoice } from './PracticeChoice'
import { atLeastOneRole, RoleChoice } from './roles'

interface Values extends Pick<NewUser, 'name' | 'username' | 'email' | 'password'> {
  roles: Role[]
  access: UserPractices
}

const EMPTY: Partial<Values> = { roles: [], access: NO_PRACTICES }

export function NewUserPage() {
  const { me } = useSession()
  const roles = useListRoles<RoleBook, Error>()
  const client = useQueryClient()
  const navigate = useNavigate()

  async function add({ access, ...person }: Values) {
    const { id } = await addUser({ ...person, ...access })
    void client.invalidateQueries({ queryKey: getListUsersQueryKey() })
    await navigate(`/admin/users/${id}`)
  }

  if (roles.isPending) return <StateView kind="loading" shape="form" label="Loading the roles" />
  if (roles.error) return <StateView kind="error" title="The roles could not be loaded" failure={roles.error} onRetry={roles.refetch} />
  return (
    <>
      <PageHeader title="Add user" />
      <FormPage<Values> submit="Add user" saved="User added" initial={EMPTY} onSave={add}>
        <FormField name="name" label="Name" check={filled('the name')}>
          <Input autoComplete="off" />
        </FormField>
        <FormField name="username" label="User name" check={matches(/^[a-z][a-z0-9._-]{2,39}$/, 'Write 3 to 40 small letters, digits, dots or dashes, a letter first.')}>
          <Input autoComplete="off" autoCapitalize="none" spellCheck={false} />
        </FormField>
        <FormField name="email" label="E-mail" check={matches(/^[^\s@]+@[^\s@]+$/, 'Write an e-mail address.')}>
          <Input type="email" autoComplete="off" />
        </FormField>
        <FormField name="password" label="First password, changed at the first sign-in" check={matches(/^.{12,128}$/, 'Write 12 to 128 characters.')}>
          <Input.Password autoComplete="new-password" />
        </FormField>
        <FormField name="roles" label="Roles" check={atLeastOneRole}>
          <RoleChoice book={roles.data} />
        </FormField>
        <FormField name="access" label="Practices">
          <PracticeChoice practices={me.practices} />
        </FormField>
      </FormPage>
    </>
  )
}
