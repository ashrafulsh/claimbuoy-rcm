import { useQueryClient } from '@tanstack/react-query'
import { useParams } from 'react-router'
import {
  changeUserPractices,
  changeUserRoles,
  deactivateUser,
  getGetMeQueryKey,
  getGetUserQueryKey,
  getListUsersQueryKey,
  useGetUser,
  useListRoles,
  type RoleBook,
  type User,
  type UserPractices,
  type UserRoles,
} from '../../target/generated/billing'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ConfirmAction, FormField, FormPage, PageHeader, StateView, StatusTag } from '../ui'
import { asRead, isMissing } from './fields'
import { PracticeChoice, practicesOf } from './PracticeChoice'
import { atLeastOneRole, RoleChoice, roleNames } from './roles'
import { USER_STATES } from './UsersPage'

interface Access {
  access: UserPractices
}

const rolesOf = ({ roles }: User): UserRoles => ({ roles })
const accessOf = ({ allPractices, practiceIds }: User): Access => ({ access: { allPractices, practiceIds } })

interface EditorProps {
  user: User
  book: RoleBook
  onChanged: (user: User) => number
  onLoadNewer: <V>(valuesOf: (user: User) => V) => Promise<{ values: V; version: number }>
}

function Editor({ user, book, onChanged, onLoadNewer }: EditorProps) {
  const { me } = useSession()
  return (
    <>
      <section>
        <h2>Roles</h2>
        <FormPage<UserRoles>
          submit="Save roles"
          saved="Roles saved. This person signs in again to use them."
          initial={rolesOf(user)}
          version={user.version}
          onSave={async (roles, version) => onChanged(await changeUserRoles(user.id, roles, asRead(version)))}
          onLoadNewer={() => onLoadNewer(rolesOf)}
        >
          <FormField name="roles" label="May work as" check={atLeastOneRole}>
            <RoleChoice book={book} />
          </FormField>
        </FormPage>
      </section>
      <section>
        <h2>Practices</h2>
        {user.roles.includes('TENANT_ADMIN') ? (
          <p>An administrator sees every practice.</p>
        ) : (
          <FormPage<Access>
            submit="Save practices"
            saved="Practices saved"
            initial={accessOf(user)}
            version={user.version}
            onSave={async ({ access }, version) => onChanged(await changeUserPractices(user.id, access, asRead(version)))}
            onLoadNewer={() => onLoadNewer(accessOf)}
          >
            <FormField name="access" label="Sees the claims of">
              <PracticeChoice practices={me.practices} />
            </FormField>
          </FormPage>
        )}
      </section>
      <section>
        <h2>Account</h2>
        <ConfirmAction
          action="Deactivate"
          object={user.name}
          effect="The account is closed and open sessions end. What this person did stays in the records. The account cannot be opened again."
          onConfirm={async () => {
            onChanged(await deactivateUser(user.id))
          }}
        />
      </section>
    </>
  )
}

function Facts({ user }: { user: User }) {
  const { me } = useSession()
  return (
    <dl className="cb-facts">
      <dt>Roles</dt>
      <dd>{roleNames(user.roles)}</dd>
      <dt>Practices</dt>
      <dd>{practicesOf(user, me, ({ name }) => name)}</dd>
    </dl>
  )
}

export function UserPage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const client = useQueryClient()
  const { data: user, error, isPending, refetch } = useGetUser<User, Error>(id)
  const roles = useListRoles<RoleBook, Error>()

  function changed(next: User) {
    client.setQueryData(getGetUserQueryKey(id), next)
    void client.invalidateQueries({ queryKey: getListUsersQueryKey() })
    void client.invalidateQueries({ queryKey: getGetMeQueryKey() })
    return next.version
  }

  async function newer<V>(valuesOf: (user: User) => V) {
    const { data } = await refetch({ throwOnError: true })
    if (!data) throw new Error('This person could not be read.')
    return { values: valuesOf(data), version: data.version }
  }

  if (!user && error && isMissing(error)) return <EntryNotFound what="user" list="the list of users" />
  if (isPending || roles.isPending) return <StateView kind="loading" shape="form" label="Loading the user" />
  const failure = user ? roles.error : error
  if (!user || !roles.data) {
    return <StateView kind="error" title="This user could not be loaded" failure={failure ?? { message: 'Try again in a moment.' }} onRetry={user ? roles.refetch : refetch} />
  }
  return (
    <>
      <PageHeader title={user.name}>
        <p className="cb-facts-line">
          <StatusTag state={user.status} states={USER_STATES} />
          <span>{user.username}</span>
          <span>{user.email}</span>
        </p>
      </PageHeader>
      {user.status === 'ACTIVE' && may('user.write') ? <Editor user={user} book={roles.data} onChanged={changed} onLoadNewer={newer} /> : <Facts user={user} />}
    </>
  )
}
