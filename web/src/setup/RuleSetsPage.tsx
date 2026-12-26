import { useListRuleSets, type RuleSetHead, type RuleSetPage as Sets } from '../../target/generated/billing'
import { DataTable, PageHeader, useAddress, type Column } from '../ui'
import { RULE_SET_STATES } from './claimRules'

const COLUMNS: Column<RuleSetHead>[] = [
  { name: 'number', title: 'Rule set', type: 'text', width: 130, value: ({ number }) => `Set ${String(number)}`, to: ({ id }) => `/setup/rules/${id}` },
  { name: 'state', title: 'State', type: 'state', width: 130, value: ({ state }) => state, states: RULE_SET_STATES },
  { name: 'from', title: 'Used from', type: 'time', width: 150, value: ({ effectiveFrom }) => effectiveFrom },
  { name: 'rules', title: 'Rules', type: 'number', unit: '', width: 90, value: ({ ruleCount }) => ruleCount },
  { name: 'by', title: 'Published by', type: 'text', width: 200, value: ({ publishedBy }) => publishedBy },
  { name: 'note', title: 'Note', type: 'text', value: ({ note }) => note },
]

export function RuleSetsPage() {
  const cursor = useAddress().read('cursor') ?? undefined
  const list = useListRuleSets<Sets, Error>(cursor ? { cursor } : {})
  return (
    <>
      <PageHeader title="Claim rules">
        <span>What every visit is checked against before a claim is made. A published set never changes, open it to start the next one from it.</span>
      </PageHeader>
      <DataTable name="rule-sets" label="Rule sets" answer={{ ...list, data: list.data?.items }} columns={COLUMNS} rowId={({ id }) => id} next={list.data?.next} empty={{ title: 'No rule set yet' }} />
    </>
  )
}
