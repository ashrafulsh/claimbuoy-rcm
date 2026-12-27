import type { AppealLevel, PayerRuleTerms } from '../../target/generated/billing'
import { filled } from '../admin/fields'
import { DayInput, FormField, FormPage, InputNumber, Select } from '../ui'
import { AppealLevels } from './AppealLevels'
import { Tick } from './PayerFields'
import { POLICIES, ROUTES } from './rules'
import { choices } from './words'

const number = (value: unknown) => (typeof value === 'number' ? undefined : 'Write a number.')
const codes = (all: unknown) => ((all as string[]).every((code) => /^(\*|[A-Z0-9.-]{1,19}\*?)$/.test(code)) ? undefined : 'Write codes in capital letters and digits. A star may stand at the end.')
const everyDays = (levels: unknown) => ((levels as Partial<AppealLevel>[]).every(({ days }) => typeof days === 'number') ? undefined : 'Write the days of every appeal.')

const UNITS = [
  { value: 'DAY', label: 'days' },
  { value: 'YEAR', label: 'years' },
]
const SECOND_PAYER = [
  { value: 'PRIMARY_REMIT_DATE', label: 'The answer of the first payer' },
  { value: 'SERVICE_DATE', label: 'The date of service' },
]

interface RuleFormProps {
  submit: string
  saved: string
  initial: Partial<PayerRuleTerms>
  version: number
  onSave: (terms: PayerRuleTerms, version: number) => Promise<unknown>
  onLoadNewer: () => Promise<{ values: Partial<PayerRuleTerms>; version: number }>
}

function sent({ lastDay, overpaymentDays, authUrgentHours, authStandardDays, ...terms }: PayerRuleTerms): PayerRuleTerms {
  return {
    ...terms,
    ...(lastDay ? { lastDay } : {}),
    ...(overpaymentDays ? { overpaymentDays } : {}),
    ...(authUrgentHours ? { authUrgentHours } : {}),
    ...(authStandardDays ? { authStandardDays } : {}),
  }
}

export function RuleForm({ onSave, ...rest }: RuleFormProps) {
  return (
    <FormPage<PayerRuleTerms> {...rest} onSave={(terms, version) => onSave(sent(terms), version)}>
      <div className="cb-pair">
        <FormField name="firstDay" label="First day of service" check={filled('the first day')}>
          <DayInput />
        </FormField>
        <FormField name="lastDay" label="Last day, empty while there is no end">
          <DayInput />
        </FormField>
      </div>
      <div className="cb-pair">
        <FormField name="filingValue" label="First claim is due within" check={number}>
          <InputNumber min={1} max={3650} precision={0} />
        </FormField>
        <FormField name="filingUnit" label="Counted in">
          <Select options={UNITS} />
        </FormField>
      </div>
      <FormField name="secondaryFilingBasis" label="Claim to a second payer is counted from">
        <Select options={SECOND_PAYER} />
      </FormField>
      <FormField name="correctedClaimPolicy" label="A corrected claim">
        <Select options={choices(POLICIES)} />
      </FormField>
      <FormField name="correctedFilingDays" label="Corrected claim is due within, from the first answer" check={number}>
        <InputNumber min={1} max={3650} precision={0} suffix="days" />
      </FormField>
      <FormField name="priorAuthRoute" label="Prior authorization goes by">
        <Select options={choices(ROUTES)} />
      </FormField>
      <FormField name="authRequiredFor" label="Codes that need an authorization, ZZ3* for all that begin with ZZ3" check={codes}>
        <Select mode="tags" open={false} suffixIcon={null} tokenSeparators={[',', ' ']} placeholder="None" />
      </FormField>
      <div className="cb-pair">
        <FormField name="authUrgentHours" label="Urgent request is answered within">
          <InputNumber min={1} max={720} precision={0} suffix="hours" />
        </FormField>
        <FormField name="authStandardDays" label="Any other request within">
          <InputNumber min={1} max={365} precision={0} suffix="days" />
        </FormField>
      </div>
      <FormField name="appealLevels" label="Appeals, one after the other" check={everyDays}>
        <AppealLevels />
      </FormField>
      <FormField name="noticePresumedDays" label="A letter counts as received after" check={number}>
        <InputNumber min={0} max={60} precision={0} suffix="days" />
      </FormField>
      <div className="cb-pair">
        <FormField name="fileAnswerHours" label="The clearinghouse says it read a file within" check={number}>
          <InputNumber min={1} max={720} precision={0} suffix="hours" />
        </FormField>
        <FormField name="claimAnswerDays" label="A first answer about a claim comes within" check={number}>
          <InputNumber min={1} max={365} precision={0} suffix="days" />
        </FormField>
      </div>
      <FormField name="decisionDays" label="A claim is decided within, then the payer is asked" check={number}>
        <InputNumber min={1} max={365} precision={0} suffix="days" />
      </FormField>
      <FormField name="overpaymentDays" label="Money paid too much goes back within, empty without a fixed time">
        <InputNumber min={1} max={3650} precision={0} suffix="days" />
      </FormField>
      <FormField name="omitsPatientShareInReversal" label="Reversals">
        <Tick>Leaves out the share of the patient when it reverses a claim</Tick>
      </FormField>
    </FormPage>
  )
}
