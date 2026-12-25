import { recordPriorAuth, type PriorAuth, type PriorAuthDecision, type PriorAuthGiven } from '../../target/generated/billing'
import { asRead, filled } from '../admin/fields'
import { DayInput, FormField, FormPage, Input, InputNumber, Select, useField } from '../ui'

const DECISIONS: { value: PriorAuthDecision['state']; label: string }[] = [
  { value: 'APPROVED', label: 'Approved' },
  { value: 'PARTIAL', label: 'Approved in part' },
  { value: 'DENIED', label: 'Denied' },
]

const asAsked = ({ lines }: PriorAuth): PriorAuthDecision => ({
  state: 'APPROVED',
  lines: lines.map(({ code, requestedUnits, wantedFrom, wantedTo }) => ({ code, units: requestedUnits, firstDay: wantedFrom, lastDay: wantedTo })),
})

function given({ code, units, firstDay, lastDay }: PriorAuthGiven): PriorAuthGiven {
  return units > 0 && firstDay && lastDay ? { code, units, firstDay, lastDay } : { code, units }
}

function Given({ request }: { request: PriorAuth }) {
  if (useField(['state']) === 'DENIED') return null
  return (
    <>
      <FormField name="number" label="Number that the payer gave" check={filled('the number')}>
        <Input autoComplete="off" spellCheck={false} maxLength={50} />
      </FormField>
      {request.lines.map(({ code }, at) => (
        <fieldset key={code} className="cb-entry">
          <legend>{code}</legend>
          <FormField name={['lines', at, 'units']} label="Approved units, 0 when none" check={(value) => (typeof value === 'number' ? undefined : 'Write a number.')}>
            <InputNumber min={0} max={99999} precision={0} />
          </FormField>
          <div className="cb-pair">
            <FormField name={['lines', at, 'firstDay']} label="Valid from">
              <DayInput />
            </FormField>
            <FormField name={['lines', at, 'lastDay']} label="Last day">
              <DayInput />
            </FormField>
          </div>
        </fieldset>
      ))}
    </>
  )
}

interface RecordAnswerProps {
  request: PriorAuth
  newer: () => Promise<PriorAuth>
  changed: () => Promise<unknown>
}

export function RecordAnswer({ request, newer, changed }: RecordAnswerProps) {
  return (
    <section>
      <h2>Record the answer of the payer</h2>
      <p>Write down what the payer said by phone or on its page. What the payer said counts, not what was asked.</p>
      <FormPage<PriorAuthDecision>
        submit="Record answer"
        saved="Answer recorded"
        refused="Not recorded"
        initial={asAsked(request)}
        version={request.version}
        onSave={async ({ state, number, reasonCode, lines = [] }, version) => {
          const code = reasonCode?.trim().toUpperCase()
          await recordPriorAuth(
            request.id,
            {
              state,
              ...(code ? { reasonCode: code } : {}),
              ...(state === 'DENIED' ? {} : { number: number?.trim() ?? '', lines: lines.map((line, at) => given({ ...line, code: request.lines[at]?.code ?? '' })) }),
            },
            asRead(version),
          )
          await changed()
        }}
        onLoadNewer={async () => {
          const read = await newer()
          return { values: asAsked(read), version: read.version }
        }}
      >
        <FormField name="state" label="The payer">
          <Select options={DECISIONS} />
        </FormField>
        <Given request={request} />
        <FormField name="reasonCode" label="Reason code of the payer, if it gave one">
          <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={30} />
        </FormField>
      </FormPage>
    </section>
  )
}
