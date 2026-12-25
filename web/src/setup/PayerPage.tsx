import { useParams } from 'react-router'
import { changePayer, type Payer, type PayerChange } from '../../target/generated/billing'
import { asRead } from '../admin/fields'
import { useSession } from '../session/session'
import { ButtonLink, FormField, FormPage, PageHeader, Select, StateView, StatusTag } from '../ui'
import { PayerPart } from './payer'
import { PayerFields } from './PayerFields'
import { RuleFacts } from './RuleFacts'
import { dayIn, phaseOf } from './rules'
import { RuleTimeline } from './RuleTimeline'
import { ACTIVE_STATES, PAYER_KINDS } from './words'

const STATES = [
  { value: 'ACTIVE', label: 'In use' },
  { value: 'INACTIVE', label: 'Not in use, no new claims' },
]

const valuesOf = ({ name, kind, claimFilingIndicator, supportsAttachments, status }: Payer): PayerChange => ({ name, kind, claimFilingIndicator, supportsAttachments, status })

export function PayerPage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const writes = may('reference.write')
  return (
    <PayerPart id={id}>
      {({ payer, rules }, { newer, changed }) => {
        const today = dayIn(Intl.DateTimeFormat().resolvedOptions().timeZone)
        const inForce = rules.find((rule) => phaseOf(rule, today) === 'now')
        return (
          <>
            <PageHeader title={payer.name} action={writes ? <ButtonLink to={`/setup/payers/${id}/rules/new`}>Add rule</ButtonLink> : undefined}>
              <p className="cb-facts-line">
                <StatusTag state={payer.status} states={ACTIVE_STATES} />
                <span>{payer.electronicId}</span>
                <span>{PAYER_KINDS[payer.kind]}</span>
              </p>
            </PageHeader>
            <section>
              <h2>Rules</h2>
              {rules.length === 0 ? (
                <StateView kind="empty" title="No rule yet">
                  <p>Without a rule no claim to this payer has a deadline.</p>
                </StateView>
              ) : (
                <RuleTimeline payer={id} rules={rules} today={today} />
              )}
              {inForce ? <RuleFacts rule={inForce} /> : null}
            </section>
            <section>
              <h2>Payer</h2>
              {writes ? (
                <FormPage<PayerChange>
                  submit="Save payer"
                  saved="Payer saved"
                  initial={valuesOf(payer)}
                  version={payer.version}
                  onSave={async (values, version) => {
                    const saved = await changePayer(id, values, asRead(version))
                    changed(saved)
                    return saved.version
                  }}
                  onLoadNewer={async () => {
                    const { payer: read } = await newer()
                    return { values: valuesOf(read), version: read.version }
                  }}
                >
                  <PayerFields />
                  <FormField name="status" label="State">
                    <Select options={STATES} />
                  </FormField>
                </FormPage>
              ) : (
                <dl className="cb-facts">
                  <dt>Claim filing indicator</dt>
                  <dd>{payer.claimFilingIndicator}</dd>
                  <dt>Attachments</dt>
                  <dd>{payer.supportsAttachments ? 'Electronic' : 'By post'}</dd>
                </dl>
              )}
            </section>
          </>
        )
      }}
    </PayerPart>
  )
}
