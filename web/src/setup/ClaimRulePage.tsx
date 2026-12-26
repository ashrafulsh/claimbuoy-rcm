import { useNavigate, useParams } from 'react-router'
import { addRule, changeRule, removeRule, useListPayers, type PayerPage, type Rule, type RuleSet } from '../../target/generated/billing'
import { asRead, filled, matches, picked } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ConfirmAction, FormField, FormPage, Input, PageHeader, Select, StatusTag } from '../ui'
import { NEW_RULE, RULE_SET_STATES, ruleOf, ruleValuesOf, SEVERITY_WORDS, TARGET_WORDS, withPlaces, type RuleValues } from './claimRules'
import { ConditionInput } from './ConditionInput'
import { readText, textOf } from './conditions'
import { NoRuleSet, useRuleSet } from './RuleSetPage'
import { choices } from './words'

function conditionFault(value: unknown) {
  const read = readText(typeof value === 'string' ? value : '')
  return 'fault' in read ? read.fault : undefined
}

function Fields() {
  const { me } = useSession()
  const { data } = useListPayers<PayerPage, Error>({ limit: 100 })
  return (
    <>
      <div className="cb-pair">
        <FormField name="code" label="Code" check={matches(/^\s*[A-Za-z][A-Za-z0-9]{1,9}-[0-9]{3}\s*$/, 'Write a code such as AUTH-001.')}>
          <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={14} />
        </FormField>
        <FormField name="severity" label="Weight">
          <Select options={choices(SEVERITY_WORDS)} />
        </FormField>
      </div>
      <FormField name="name" label="Name" check={filled('the name')}>
        <Input autoComplete="off" maxLength={80} />
      </FormField>
      <div className="cb-pair">
        <FormField name="payers" label="Only for these payers, empty for all">
          <Select mode="multiple" optionFilterProp="label" options={(data?.items ?? []).map(({ electronicId, name }) => ({ value: electronicId, label: `${name} (${electronicId})` }))} />
        </FormField>
        <FormField name="practices" label="Only for these clients, empty for all">
          <Select mode="multiple" optionFilterProp="label" options={me.practices.map(({ code, name }) => ({ value: code, label: `${name} (${code})` }))} />
        </FormField>
      </div>
      <FormField name="condition" label="A finding exists when" check={conditionFault}>
        <ConditionInput />
      </FormField>
      <FormField name="message" label="Finding, a field between { and } shows its value, such as {line.no}" check={filled('what is wrong')}>
        <Input.TextArea rows={2} maxLength={300} />
      </FormField>
      <FormField name="fix" label="How to repair it" check={filled('how to repair it')}>
        <Input.TextArea rows={2} maxLength={300} />
      </FormField>
      <FormField name="target" label="Where it is repaired" check={picked('the place')}>
        <Select options={choices(TARGET_WORDS)} />
      </FormField>
    </>
  )
}

function Facts({ rule }: { rule: Rule }) {
  const facts = [
    ['Weight', SEVERITY_WORDS[rule.severity]],
    ['Payers', rule.payers?.join(', ') || 'All'],
    ['Clients', rule.practices?.join(', ') || 'All'],
    ['Finding', rule.message],
    ['How to repair it', rule.fix],
    ['Where it is repaired', TARGET_WORDS[rule.target]],
  ]
  return (
    <>
      <dl className="cb-facts">
        {facts.map(([name, value]) => (
          <div key={name} className="cb-fact">
            <dt>{name}</dt>
            <dd dir="auto">{value}</dd>
          </div>
        ))}
      </dl>
      <section>
        <h2>A finding exists when</h2>
        <pre className="cb-raw cb-narrow">{textOf(rule.condition)}</pre>
      </section>
    </>
  )
}

function Editor({ set, code, newer, changed }: { set: RuleSet; code: string | undefined; newer: () => Promise<RuleSet>; changed: (set: RuleSet) => void }) {
  const navigate = useNavigate()
  const { id, version } = set.head
  const kept = set.rules.find(({ rule }) => rule.code === code)
  const list = `/setup/rules/${id}`

  async function save(values: RuleValues, read: number) {
    const rule = ruleOf(values)
    const next = await withPlaces(kept ? changeRule(id, kept.id, rule, asRead(read)) : addRule(id, rule, asRead(read)))
    changed(next)
    await navigate(list)
  }

  return (
    <>
      <FormPage<RuleValues>
        submit={kept ? 'Save rule' : 'Add rule'}
        saved="Rule saved"
        initial={kept ? ruleValuesOf(kept.rule) : NEW_RULE}
        version={version}
        onSave={save}
        onLoadNewer={async () => {
          const read = await newer()
          const rule = read.rules.find((one) => one.id === kept?.id)?.rule
          return { values: rule ? ruleValuesOf(rule) : NEW_RULE, version: read.head.version }
        }}
      >
        <Fields />
      </FormPage>
      {kept ? (
        <section>
          <h2>Not needed any more?</h2>
          <ConfirmAction
            action="Remove rule"
            object={kept.rule.code}
            effect="The rule leaves this draft. Sets that were published keep it."
            onConfirm={async () => {
              changed(await removeRule(id, kept.id, asRead(version)))
              await navigate(list)
            }}
          />
        </section>
      ) : null}
    </>
  )
}

export function ClaimRulePage() {
  const { id = '', code } = useParams()
  const { may } = useSession()
  const { data: set, error, isPending, refetch, changed } = useRuleSet(id)
  if (!set) return <NoRuleSet isPending={isPending} error={error} refetch={refetch} />
  const rule = set.rules.find((one) => one.rule.code === code)?.rule
  const { number, state } = set.head
  if (code !== undefined && !rule) return <EntryNotFound what="rule" list={`rule set ${String(number)}`} />
  const isEditable = state === 'DRAFT' && may('scrub.rule.write')
  return (
    <>
      <PageHeader title={rule ? `${rule.code} ${rule.name}` : 'Add rule'}>
        <p className="cb-facts-line">
          <span>Rule set {number}</span>
          <StatusTag state={state} states={RULE_SET_STATES} />
        </p>
      </PageHeader>
      {isEditable ? (
        <Editor
          key={code ?? 'new'}
          set={set}
          code={code}
          changed={changed}
          newer={async () => {
            const { data } = await refetch({ throwOnError: true })
            if (!data) throw new Error('The rules could not be read.')
            return data
          }}
        />
      ) : null}
      {!isEditable && rule ? <Facts rule={rule} /> : null}
      {!isEditable && !rule ? <p>A set that was published never changes. Start the next set from it.</p> : null}
    </>
  )
}
