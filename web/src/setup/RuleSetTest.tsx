import { useQueryClient } from '@tanstack/react-query'
import type { ReactNode } from 'react'
import { Link } from 'react-router'
import {
  getGetRuleTestQueryKey,
  publishRuleSet,
  testRules,
  useGetRuleTest,
  useListRuleSets,
  type RuleSet,
  type RuleSetPage,
  type RuleSetPublishing,
  type RuleTest,
  type RuleTestResult,
  type RuleTestVisit,
} from '../../target/generated/billing'
import { asRead, isMissing } from '../admin/fields'
import { useSession } from '../session/session'
import { ActionButton, DataTable, DayInput, FormField, FormPage, Input, StateView, When, type Column } from '../ui'
import { oftenOf, SEVERITY_STATES, shareOf } from './claimRules'
import { Tick } from './PayerFields'
import { dayIn } from './rules'

const BETWEEN_READS = 2_000
const LONGEST_TEST = 10 * 60_000

const resultColumns = (visits: number): Column<RuleTestResult>[] => [
  { name: 'code', title: 'Rule', type: 'text', value: ({ code }) => code },
  { name: 'severity', title: 'Weight', type: 'state', width: 120, value: ({ severity }) => severity, states: SEVERITY_STATES },
  { name: 'total', title: 'Fires on', type: 'number', unit: '', width: 110, value: ({ total }) => total },
  { name: 'share', title: 'Share', type: 'text', width: 100, value: ({ total }) => shareOf(total, visits) },
  { name: 'added', title: 'New findings', type: 'number', unit: '', width: 130, value: ({ added }) => added },
  { name: 'lost', title: 'Findings gone', type: 'number', unit: '', width: 130, value: ({ lost }) => lost },
]

function Examples({ title, count, visits }: { title: string; count: number; visits: RuleTestVisit[] }) {
  return (
    <section>
      <h3>{title}</h3>
      {count === 0 ? <p>None.</p> : null}
      {count > 0 && visits.length === 0 ? <p>Only on visits of clients that are not yours.</p> : null}
      <ul className="cb-levels">
        {visits.map(({ encounterId, patientNumber, serviceDate }) => (
          <li key={encounterId}>
            <Link to={`/encounters/${encounterId}`}>{patientNumber}</Link> on <When at={serviceDate} />
          </li>
        ))}
      </ul>
    </section>
  )
}

function Result({ test }: { test: RuleTest }) {
  if (test.visits === 0) return <p>There is no final visit yet, so nothing could be compared.</p>
  return (
    <>
      <p>
        Compared on the {test.visits.toLocaleString('en-US')} newest final visits with the set that is used today, <When at={test.finishedAt ?? test.requestedAt} />.
      </p>
      <DataTable
        name="rule-test"
        prefix="test"
        label="Result of the test"
        answer={{ data: test.results, error: null, isPending: false, dataUpdatedAt: 0, refetch: () => undefined }}
        columns={resultColumns(test.visits)}
        rowId={({ code }) => code}
        empty={{ title: 'No rule fires on any of these visits' }}
        detail={{
          title: ({ code }) => `${code}, up to 5 examples`,
          body: ({ added, lost, addedVisits, lostVisits }) => (
            <>
              <Examples title="New findings" count={added} visits={addedVisits} />
              <Examples title="Findings gone" count={lost} visits={lostVisits} />
            </>
          ),
        }}
      />
    </>
  )
}

function useWaiting() {
  const { data } = useListRuleSets<RuleSetPage, Error>({ limit: 100 })
  const today = dayIn(Intl.DateTimeFormat().resolvedOptions().timeZone)
  return (data?.items ?? []).filter(({ state, effectiveFrom }) => state === 'PUBLISHED' && effectiveFrom && effectiveFrom > today)
}

interface PublishValues extends RuleSetPublishing {
  oftenAccepted?: boolean
}

function Publish({ set, test, onPublished }: { set: RuleSet; test: RuleTest | undefined; onPublished: (set: RuleSet) => void }) {
  const waiting = useWaiting()
  const often = test ? oftenOf(test) : []
  return (
    <section>
      <h2>Publish</h2>
      <p>From the chosen day on every visit is checked by this set. It cannot be changed any more after that.</p>
      {waiting.map(({ id, number, effectiveFrom }) => (
        <p key={id}>
          Set {number} waits for <When at={effectiveFrom ?? ''} />. If this set begins on that day or before, set {number} is never used.
        </p>
      ))}
      <FormPage<PublishValues>
        submit="Publish"
        saved="Published"
        refused="Not published"
        initial={{}}
        version={set.head.version}
        onSave={async ({ effectiveFrom, note, oftenAccepted }, version) => {
          const said = note?.trim()
          onPublished(
            await publishRuleSet(set.head.id, { ...(effectiveFrom ? { effectiveFrom } : {}), ...(said ? { note: said } : {}), ...(oftenAccepted ? { oftenAccepted } : {}) }, asRead(version)),
          )
        }}
      >
        <FormField name="effectiveFrom" label="First day, empty for today">
          <DayInput />
        </FormField>
        <FormField name="note" label="What is different, for the history">
          <Input autoComplete="off" maxLength={200} />
        </FormField>
        {test && often.length > 0 ? (
          <FormField name="oftenAccepted" label="Fires on more than a quarter of the visits">
            <Tick>{`${often.map(({ code, total }) => `${code} (${shareOf(total, test.visits)})`).join(', ')} is meant to fire that often`}</Tick>
          </FormField>
        ) : null}
      </FormPage>
    </section>
  )
}

function stateOf(test: RuleTest | undefined, version: number): ReactNode {
  if (!test) return <p>Before the set can be published, it is tried on up to 5,000 of the newest final visits. Nothing is changed by that.</p>
  if (test.state === 'FAILED') return <p>The last test broke off. Start it again.</p>
  if (test.state === 'DONE' && test.setVersion !== version) return <p>The rules were changed after this test, so it has to run again.</p>
  return null
}

export function RuleSetTest({ set, onPublished }: { set: RuleSet; onPublished: (set: RuleSet) => void }) {
  const { may } = useSession()
  const client = useQueryClient()
  const { id, version } = set.head
  const { data: test, error, isPending, dataUpdatedAt, refetch } = useGetRuleTest<RuleTest, Error>(id, {
    query: { refetchInterval: ({ state }) => ((state.data as RuleTest | undefined)?.state === 'RUNNING' ? BETWEEN_READS : false) },
  })
  const isStuck = test?.state === 'RUNNING' && dataUpdatedAt - Date.parse(test.requestedAt) > LONGEST_TEST
  const isRunning = test?.state === 'RUNNING' && !isStuck
  return (
    <>
      <section aria-label="Test">
        <h2>Test</h2>
        {isPending ? <StateView kind="loading" label="Loading the last test" /> : null}
        {!isPending && !test && !isMissing(error) ? <StateView kind="error" title="The last test could not be loaded" failure={error} onRetry={refetch} /> : null}
        {isPending ? null : stateOf(isStuck ? { ...test, state: 'FAILED' } : test, version)}
        <div role="status">{isRunning ? <p>The test is running. The result appears here.</p> : null}</div>
        {test?.state === 'DONE' ? <Result test={test} /> : null}
        {may('scrub.rule.write') && !isRunning ? (
          <ActionButton
            action="Run test"
            running="Starting"
            onAct={async () => {
              client.setQueryData(getGetRuleTestQueryKey(id), await testRules(id, asRead(version)))
            }}
          />
        ) : null}
      </section>
      {may('scrub.rule.approve') ? <Publish set={set} test={test?.state === 'DONE' && test.setVersion === version ? test : undefined} onPublished={onPublished} /> : null}
    </>
  )
}
