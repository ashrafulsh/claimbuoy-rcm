import { useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router'
import {
  getCountScrubFindingsQueryKey,
  getGetEncounterScrubQueryKey,
  getListScrubFindingsQueryKey,
  overrideScrubFinding,
  scrubEncounter,
  useGetEncounterScrub,
  type Encounter,
  type ScrubFinding,
  type ScrubRun,
} from '../../target/generated/billing'
import { isMissing } from '../admin/fields'
import { useSession } from '../session/session'
import { ActionButton, ConfirmAction, ReasonText, StateView, When } from '../ui'
import { inOrder, repairOf, verdictOf } from './findings'

function Values({ inputs }: Pick<ScrubFinding, 'inputs'>) {
  if (inputs.length === 0) return null
  return (
    <details>
      <summary>Values that the rule read</summary>
      <dl className="cb-facts">
        {inputs.map(({ field, value }) => (
          <div key={field} className="cb-fact">
            <dt>{field}</dt>
            <dd dir="auto">{value}</dd>
          </div>
        ))}
      </dl>
    </details>
  )
}

function Finding({ finding, run, visit, onChange }: { finding: ScrubFinding; run: ScrubRun; visit: Encounter; onChange: (run: ScrubRun) => void }) {
  const { may } = useSession()
  const { id, code, name, severity, overridden, overrideReason, message, fix, inputs } = finding
  const stops = severity === 'ERROR' && !overridden
  return (
    <ReasonText
      weight={overridden ? 'ACCEPTED' : severity}
      message={message}
      fix={fix}
      repair={repairOf({ ...finding, encounterId: visit.id, patientId: visit.patientId, state: visit.state }, may)}
    >
      <p className="cb-muted">
        {may('scrub.rule.read') ? <Link to={`/setup/rules/${run.ruleSetId}/${code}`}>{code}</Link> : code} {name}
      </p>
      {overridden ? <p dir="auto">Accepted because: {overrideReason}</p> : null}
      <Values inputs={inputs} />
      {stops && visit.state !== 'VOIDED' && may('scrub.rule.approve') ? (
        <ConfirmAction
          action="Accept anyway"
          object={code}
          effect="The claim goes out although this rule stops it. This holds until the visit changes."
          askReason
          longest={200}
          onConfirm={async (reason) => {
            onChange(await overrideScrubFinding(id, { reason }))
          }}
        />
      ) : null}
    </ReasonText>
  )
}

export function ClaimCheck({ visit }: { visit: Encounter }) {
  const { may } = useSession()
  const client = useQueryClient()
  const { data: run, error, isPending, refetch } = useGetEncounterScrub<ScrubRun, Error>(visit.id)

  function changed(next: ScrubRun) {
    client.setQueryData(getGetEncounterScrubQueryKey(visit.id), next)
    void client.invalidateQueries({ queryKey: [getListScrubFindingsQueryKey()[0]] })
    void client.invalidateQueries({ queryKey: [getCountScrubFindingsQueryKey()[0]] })
  }

  if (isPending) return <StateView kind="loading" shape="text" label="Loading the check of the claim" />
  if (!run && !isMissing(error)) return <StateView kind="error" title="The check of the claim could not be loaded" failure={error} onRetry={refetch} />
  if (!run && visit.state === 'VOIDED') return null
  return (
    <section aria-label="Check of the claim">
      <h2>Check of the claim</h2>
      {run ? (
        <>
          <p>
            {verdictOf(run.findings)}{' '}
            <span className="cb-muted">
              Checked <When at={run.at} /> by {may('scrub.rule.read') ? <Link to={`/setup/rules/${run.ruleSetId}`}>rule set {run.setNumber}</Link> : `rule set ${String(run.setNumber)}`}.
            </span>
          </p>
          {run.findings.length > 0 ? (
            <ul className="cb-reasons">
              {inOrder(run.findings).map((finding) => (
                <li key={finding.id}>
                  <Finding finding={finding} run={run} visit={visit} onChange={changed} />
                </li>
              ))}
            </ul>
          ) : null}
        </>
      ) : (
        <p>This visit was not checked against the rules yet. That happens by itself when it is made final.</p>
      )}
      {may('scrub.finding.write') && visit.state !== 'VOIDED' ? (
        <ActionButton
          action={run ? 'Check again' : 'Check now'}
          running={visit.state === 'OPEN' ? 'Checking what is saved' : 'Checking'}
          onAct={async () => {
            changed(await scrubEncounter(visit.id))
          }}
        />
      ) : null}
    </section>
  )
}
