import { useQueryClient } from '@tanstack/react-query'
import { changeAdjustmentRole, getListAdjustmentRolesQueryKey, useListAdjustmentRoles, type AdjustmentRole, type AdjustmentRoleChange, type AdjustmentRolePage as Page } from '../../target/generated/billing'
import { asRead } from '../admin/fields'
import { useSession } from '../session/session'
import { ButtonLink, DataTable, FormField, FormPage, PageHeader, Select, useAddress, type Column } from '../ui'
import { choices, GROUPS, MEANINGS } from './words'

const COLUMNS: Column<AdjustmentRole>[] = [
  { name: 'reason', title: 'Reason', type: 'text', width: 110, value: ({ reasonCode }) => reasonCode },
  { name: 'group', title: 'Group', type: 'text', width: 260, value: ({ group }) => GROUPS[group] },
  { name: 'meaning', title: 'Counts as', type: 'text', width: 280, value: ({ role }) => MEANINGS[role] },
  { name: 'payer', title: 'For', type: 'text', value: ({ payerId, payerName }) => (payerId ? payerName : 'Every payer') },
]

function Details({ mapping, refetch }: { mapping: AdjustmentRole; refetch: () => Promise<{ data?: Page }> }) {
  const { may } = useSession()
  const client = useQueryClient()
  const again = () => client.invalidateQueries({ queryKey: getListAdjustmentRolesQueryKey() })

  async function newer() {
    const { data } = await refetch()
    const found = data?.items.find(({ id }) => id === mapping.id)
    if (!found) throw new Error('The newer version could not be loaded.')
    return { values: { role: found.role }, version: found.version }
  }

  if (!may('reference.write')) return <p>{MEANINGS[mapping.role]}</p>
  return (
    <FormPage<AdjustmentRoleChange>
      submit="Save meaning"
      saved="Meaning saved"
      initial={{ role: mapping.role }}
      version={mapping.version}
      onSave={async (change, version) => {
        const saved = await changeAdjustmentRole(mapping.id, change, asRead(version))
        void again()
        return saved.version
      }}
      onLoadNewer={newer}
    >
      <FormField name="role" label="Counts as">
        <Select options={choices(MEANINGS)} />
      </FormField>
      <p className="cb-muted">Money that is posted already stays as it was posted. The change counts from the next payment on.</p>
    </FormPage>
  )
}

export function AdjustmentRolesPage() {
  const { may } = useSession()
  const cursor = useAddress().read('cursor')
  const { data, error, isPending, dataUpdatedAt, refetch } = useListAdjustmentRoles<Page, Error>(cursor ? { cursor } : {})
  return (
    <>
      <PageHeader title="Adjustment reasons" action={may('reference.write') ? <ButtonLink to="/setup/adjustment-roles/new">Add reason</ButtonLink> : undefined}>
        <span>What each reason on a payment means for the money. A meaning for one payer goes before the one for every payer.</span>
      </PageHeader>
      <DataTable
        name="adjustment-roles"
        label="Adjustment reasons"
        answer={{ data: data?.items, error, isPending, dataUpdatedAt, refetch }}
        next={data?.next}
        columns={COLUMNS}
        rowId={({ id }) => id}
        detail={{ title: ({ reasonCode, payerName }) => `${reasonCode} for ${payerName ?? 'every payer'}`, body: (mapping) => <Details mapping={mapping} refetch={refetch} /> }}
        empty={{ title: 'No reason has a meaning yet', next: may('reference.write') ? <p>A payment with an unknown reason waits for a person. Add the reasons your payers use.</p> : undefined }}
      />
    </>
  )
}
