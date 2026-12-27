import { useNavigate, useParams } from 'react-router'
import { addPayerRule, type PayerRule, type PayerRuleTerms } from '../../target/generated/billing'
import { asRead } from '../admin/fields'
import { PageHeader } from '../ui'
import { PayerPart } from './payer'
import { RuleForm } from './RuleForm'
import { termsOf } from './rules'

const USUAL: Partial<PayerRuleTerms> = {
  filingUnit: 'DAY',
  secondaryFilingBasis: 'PRIMARY_REMIT_DATE',
  correctedClaimPolicy: 'FREQ_7_8',
  priorAuthRoute: 'NONE',
  authRequiredFor: [],
  appealLevels: [],
  noticePresumedDays: 0,
  fileAnswerHours: 24,
  claimAnswerDays: 3,
  decisionDays: 21,
  omitsPatientShareInReversal: false,
}

function likeTheNewest([newest]: PayerRule[]): Partial<PayerRuleTerms> {
  if (!newest) return USUAL
  return { ...termsOf(newest), firstDay: undefined, lastDay: undefined }
}

export function NewRulePage() {
  const { id = '' } = useParams()
  const navigate = useNavigate()
  return (
    <PayerPart id={id}>
      {({ payer, rules }, { newer, changed }) => (
        <>
          <PageHeader title={`Add rule for ${payer.name}`}>
            <span>{rules.length > 0 ? 'The terms are copied from the newest rule. Give that rule a last day first if it has no end.' : 'A claim uses the rule that is valid on its date of service.'}</span>
          </PageHeader>
          <RuleForm
            submit="Add rule"
            saved="Rule added"
            initial={likeTheNewest(rules)}
            version={payer.version}
            onSave={async (terms, version) => {
              await addPayerRule(id, terms, asRead(version))
              changed()
              await navigate(`/setup/payers/${id}`)
            }}
            onLoadNewer={async () => {
              const read = await newer()
              return { values: likeTheNewest(read.rules), version: read.payer.version }
            }}
          />
        </>
      )}
    </PayerPart>
  )
}
