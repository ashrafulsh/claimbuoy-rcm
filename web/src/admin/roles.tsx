import type { Role, RoleBook } from '../../target/generated/billing'
import { Checkbox } from '../ui'

export const ROLE_NAMES: Record<Role, string> = {
  FRONT_DESK: 'Front desk',
  CODER: 'Coder',
  BILLER: 'Biller',
  POSTER: 'Payment poster',
  BILLING_MANAGER: 'Billing manager',
  FINANCE_MANAGER: 'Finance manager',
  TENANT_ADMIN: 'Administrator',
  AUDITOR: 'Auditor',
  PLATFORM_ADMIN: 'Platform operator',
}

export function roleNames(roles: Role[]) {
  return roles.map((role) => ROLE_NAMES[role]).join(', ')
}

export function atLeastOneRole(roles: unknown) {
  return Array.isArray(roles) && roles.length > 0 ? undefined : 'Choose at least one role.'
}

interface RoleChoiceProps {
  book: RoleBook
  value?: Role[]
  onChange?: (roles: Role[]) => void
}

export function RoleChoice({ book, value = [], onChange }: RoleChoiceProps) {
  const clashes = book.neverTogether.filter((pair) => pair.every((role) => value.includes(role)))
  const coded = book.roles.filter(({ role, secondFactor }) => secondFactor && value.includes(role)).map(({ role }) => role)
  return (
    <>
      <Checkbox.Group<Role>
        className="cb-choices"
        value={value}
        options={book.roles.map(({ role }) => ({ value: role, label: ROLE_NAMES[role] }))}
        onChange={(roles) => onChange?.(roles)}
      />
      <div role="status" className="cb-choice-notes">
        {clashes.map((pair) => (
          <p key={pair.join()} className="cb-danger">
            One person may not be {pair.map((role) => ROLE_NAMES[role]).join(' and ')}.
          </p>
        ))}
        {coded.length > 0 ? <p className="cb-muted">Signs in with a one-time code, because of {roleNames(coded)}.</p> : null}
      </div>
    </>
  )
}
