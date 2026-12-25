import { useNavigate, useParams } from 'react-router'
import { changePayerRule } from '../../target/generated/billing'
import { asRead } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { PageHeader, When } from '../ui'
import { PayerPart } from './payer'
import { RuleFacts } from './RuleFacts'
import { RuleForm } from './RuleForm'
import { termsOf } from './rules'

export function RulePage() {
  const { id = '', ruleId = '' } = useParams()
  const navigate = useNavigate()
  const { may } = useSession()
  return (
    <PayerPart id={id}>
      {({ payer, rules }, { newer, changed }) => {
        const rule = rules.find((one) => one.id === ruleId)
        if (!rule) return <EntryNotFound what="rule" list={`the rules of ${payer.name}`} />
        return (
          <>
            <PageHeader title={`Rule of ${payer.name}`}>
              <span>
                For services from <When at={rule.firstDay} /> {rule.lastDay ? <>to <When at={rule.lastDay} /></> : 'on'}
              </span>
            </PageHeader>
            {may('reference.write') ? (
              <RuleForm
                submit="Save rule"
                saved="Rule saved"
                initial={termsOf(rule)}
                version={payer.version}
                onSave={async (terms, version) => {
                  await changePayerRule(id, ruleId, terms, asRead(version))
                  changed()
                  await navigate(`/setup/payers/${id}`)
                }}
                onLoadNewer={async () => {
                  const read = await newer()
                  const now = read.rules.find((one) => one.id === ruleId)
                  if (!now) throw new Error('This rule is not there any more.')
                  return { values: termsOf(now), version: read.payer.version }
                }}
              />
            ) : (
              <RuleFacts rule={rule} />
            )}
          </>
        )
      }}
    </PayerPart>
  )
}
