import type { PayerRule } from '../../target/generated/billing'
import { BASES, filingLimit, inDays, LETTER_BASES, POLICIES, ROUTES } from './rules'

export function RuleFacts({ rule }: { rule: PayerRule }) {
  return (
    <dl className="cb-facts">
      <dt>First claim</dt>
      <dd>within {filingLimit(rule)} of the service</dd>
      <dt>Claim to a second payer</dt>
      <dd>counted from {BASES[rule.secondaryFilingBasis]}</dd>
      <dt>Corrected claim</dt>
      <dd>
        {POLICIES[rule.correctedClaimPolicy]}, within {inDays(rule.correctedFilingDays)} of the first answer
      </dd>
      <dt>Prior authorization</dt>
      <dd>{ROUTES[rule.priorAuthRoute]}</dd>
      <dt>Authorization needed for</dt>
      <dd>{rule.authRequiredFor.length > 0 ? rule.authRequiredFor.join(', ') : 'nothing'}</dd>
      <dt>The payer answers an urgent request</dt>
      <dd>{rule.authUrgentHours ? `within ${String(rule.authUrgentHours)} hours` : 'without a fixed time'}</dd>
      <dt>Any other request</dt>
      <dd>{rule.authStandardDays ? `within ${inDays(rule.authStandardDays)}` : 'without a fixed time'}</dd>
      <dt>Appeals</dt>
      <dd>
        {rule.appealLevels.length === 0 ? 'None' : null}
        <ol className="cb-levels">
          {rule.appealLevels.map(({ days, basis }, level) => (
            <li key={level}>
              within {inDays(days)} after {LETTER_BASES[basis]}
            </li>
          ))}
        </ol>
      </dd>
      <dt>A letter counts as received</dt>
      <dd>{rule.noticePresumedDays === 0 ? 'on its own date' : `${inDays(rule.noticePresumedDays)} after its date`}</dd>
      <dt>Silence is noticed</dt>
      <dd>
        {rule.fileAnswerHours} hours after a file, {inDays(rule.claimAnswerDays)} after a claim, and {inDays(rule.decisionDays)} without a decision
      </dd>
      <dt>Money paid too much</dt>
      <dd>{rule.overpaymentDays ? `goes back within ${inDays(rule.overpaymentDays)}` : 'no fixed time'}</dd>
      <dt>A reversal</dt>
      <dd>{rule.omitsPatientShareInReversal ? 'leaves out the share of the patient' : 'names the share of the patient'}</dd>
    </dl>
  )
}
