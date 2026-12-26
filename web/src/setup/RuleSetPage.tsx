import { useQueryClient } from '@tanstack/react-query'
import { useNavigate, useParams } from 'react-router'
import {
  copyRuleSet,
  getGetRuleSetQueryKey,
  getListRuleSetsQueryKey,
  useGetRuleSet,
  useListRuleSets,
  type KeptRule,
  type RuleSet,
  type RuleSetPage as Sets,
} from '../../target/generated/billing'
import { isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ActionButton, ButtonLink, DataTable, PageHeader, Select, StateView, StatusTag, useAddress, When, type Column } from '../ui'
import { DIFFERENCES, differencesOf, RULE_SET_STATES, SEVERITY_STATES, type Difference } from './claimRules'
import { RuleSetTest } from './RuleSetTest'

const ruleColumns = (set: string): Column<KeptRule>[] => [
  { name: 'code', title: 'Rule', type: 'text', width: 130, value: ({ rule }) => rule.code, to: ({ rule }) => `/setup/rules/${set}/${rule.code}` },
  { name: 'severity', title: 'Weight', type: 'state', width: 110, value: ({ rule }) => rule.severity, states: SEVERITY_STATES },
  { name: 'name', title: 'What it looks at', type: 'text', value: ({ rule }) => rule.name },
  { name: 'payers', title: 'Payers', type: 'text', width: 180, value: ({ rule }) => rule.payers?.join(', ') || 'All' },
  { name: 'practices', title: 'Clients', type: 'text', width: 180, value: ({ rule }) => rule.practices?.join(', ') || 'All' },
]

const DIFFERENCE_COLUMNS: Column<Difference>[] = [
  { name: 'code', title: 'Rule', type: 'text', width: 130, value: ({ code }) => code },
  { name: 'kind', title: 'Difference', type: 'state', width: 130, value: ({ kind }) => kind, states: DIFFERENCES },
  { name: 'parts', title: 'What differs', type: 'text', value: ({ kind, parts }) => (kind === 'CHANGED' ? parts.map(({ name }) => name).join(', ') : 'The whole rule') },
]

export function useRuleSet(id: string) {
  const client = useQueryClient()
  const answer = useGetRuleSet<RuleSet, Error>(id)
  return {
    ...answer,
    changed(next: RuleSet) {
      client.setQueryData(getGetRuleSetQueryKey(next.head.id), next)
      void client.invalidateQueries({ queryKey: getListRuleSetsQueryKey() })
    },
  }
}

export function NoRuleSet({ isPending, error, refetch }: { isPending: boolean; error: Error | null; refetch: () => unknown }) {
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the rules" />
  if (error && !isMissing(error)) return <StateView kind="error" title="The rules could not be loaded" failure={error} onRetry={refetch} />
  return <EntryNotFound what="rule set" list="the rule sets" />
}

function Compared({ set, other }: { set: RuleSet; other: string }) {
  const { data, error, isPending, dataUpdatedAt, refetch } = useRuleSet(other)
  return (
    <DataTable
      name="rule-differences"
      prefix="diff"
      label="Differences"
      answer={{ data: data ? differencesOf(data.rules, set.rules) : undefined, error, isPending, dataUpdatedAt, refetch }}
      columns={DIFFERENCE_COLUMNS}
      rowId={({ code }) => code}
      empty={{ title: 'The two sets say the same' }}
      detail={{
        title: ({ code }) => code,
        body: ({ parts }) =>
          parts.map(({ name, before, after }) => (
            <section key={name}>
              <h3>{name}</h3>
              {before === undefined ? null : (
                <>
                  <p className="cb-muted">Before</p>
                  <pre className="cb-raw">{before}</pre>
                </>
              )}
              {after === undefined ? null : (
                <>
                  <p className="cb-muted">In set {set.head.number}</p>
                  <pre className="cb-raw">{after}</pre>
                </>
              )}
            </section>
          )),
      }}
    />
  )
}

function Difference({ set }: { set: RuleSet }) {
  const { read, change } = useAddress()
  const { data } = useListRuleSets<Sets, Error>({ limit: 100 })
  const others = (data?.items ?? []).filter(({ id }) => id !== set.head.id)
  const chosen = read('with') ?? undefined
  if (others.length === 0) return null
  return (
    <section>
      <h2>Difference to another set</h2>
      <div className="cb-field cb-form">
        <label htmlFor="compare-with">Compare with</label>
        <Select
          id="compare-with"
          placeholder="Pick a set"
          value={chosen}
          options={others.map(({ id, number, note }) => ({ value: id, label: `Set ${String(number)}${note ? `, ${note}` : ''}` }))}
          onChange={(other: string) => {
            change({ with: other })
          }}
        />
      </div>
      {chosen ? <Compared set={set} other={chosen} /> : null}
    </section>
  )
}

export function RuleSetPage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const navigate = useNavigate()
  const { data: set, error, isPending, dataUpdatedAt, refetch, changed } = useRuleSet(id)
  if (!set) return <NoRuleSet isPending={isPending} error={error} refetch={refetch} />
  const { number, state, effectiveFrom, note, publishedAt, publishedBy } = set.head
  const writes = may('scrub.rule.write')
  const isDraft = state === 'DRAFT'
  return (
    <>
      <PageHeader title={`Rule set ${String(number)}`} action={writes && isDraft ? <ButtonLink to={`/setup/rules/${id}/new`}>Add rule</ButtonLink> : undefined}>
        <p className="cb-facts-line">
          <StatusTag state={state} states={RULE_SET_STATES} />
          {effectiveFrom ? (
            <span>
              Used from <When at={effectiveFrom} />
            </span>
          ) : null}
          {publishedAt ? (
            <span>
              Published <When at={publishedAt} /> {publishedBy ? `by ${publishedBy}` : ''}
            </span>
          ) : null}
        </p>
        {note ? <p dir="auto">{note}</p> : null}
      </PageHeader>
      {writes && !isDraft ? (
        <ActionButton
          action="Start next set from this one"
          running="Copying the rules"
          onAct={async () => {
            const copy = await copyRuleSet({ fromId: id })
            changed(copy)
            await navigate(`/setup/rules/${copy.head.id}`)
          }}
        />
      ) : null}
      <section>
        <h2>Rules</h2>
        <DataTable name="claim-rules" label="Rules" answer={{ data: set.rules, error, isPending, dataUpdatedAt, refetch }} columns={ruleColumns(id)} rowId={({ id: rule }) => rule} empty={{ title: 'No rule yet' }} />
      </section>
      {isDraft ? <RuleSetTest key={id} set={set} onPublished={changed} /> : null}
      <Difference set={set} />
    </>
  )
}
