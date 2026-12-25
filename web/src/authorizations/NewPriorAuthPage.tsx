import { useNavigate, useParams } from 'react-router'
import { addPriorAuth, type NewPriorAuth } from '../../target/generated/billing'
import { filled, matches, picked } from '../admin/fields'
import { PatientPart } from '../patients/patient'
import { coverageState, placeOf } from '../patients/values'
import { ProviderChoice } from '../setup/ProviderChoice'
import { dayIn } from '../setup/rules'
import { choices } from '../setup/words'
import { DayInput, FormField, FormList, FormPage, Input, InputNumber, PageHeader, Select, StateView } from '../ui'
import { URGENCIES } from './words'

const MOST_LINES = 20

export function NewPriorAuthPage() {
  const { id = '' } = useParams()
  const navigate = useNavigate()
  return (
    <PatientPart id={id}>
      {({ patient, coverages }) => {
        const today = dayIn(Intl.DateTimeFormat().resolvedOptions().timeZone)
        const open = (coverages?.items ?? []).filter((one) => ['now', 'later'].includes(coverageState(one, today)))
        const first = open.toSorted((one, other) => one.content.order - other.content.order)[0]
        return (
          <>
            <PageHeader title={`New prior authorization for ${patient.head.number}`}>
              <span>Ask the payer before the service. The request is written first and goes to the payer when you send it.</span>
            </PageHeader>
            {first ? (
              <FormPage<NewPriorAuth>
                submit="Write request"
                saved="Request written"
                initial={{ coverageId: first.head.id, urgency: 'STANDARD', lines: [{} as NewPriorAuth['lines'][number]] }}
                onSave={async (values) => {
                  const added = await addPriorAuth({ ...values, lines: values.lines.map((line) => ({ ...line, code: line.code.trim().toUpperCase() })) })
                  await navigate(`/prior-auths/${added.id}`)
                }}
              >
                <FormField name="coverageId" label="Payer" check={picked('the payer')}>
                  <Select options={open.map(({ head, payerName, content }) => ({ value: head.id, label: `${payerName}, ${content.memberId} (${placeOf(content.order).toLowerCase()})` }))} />
                </FormField>
                <div className="cb-pair">
                  <FormField name="providerId" label="Who gives the service" check={picked('the provider')}>
                    <ProviderChoice practiceId={patient.practiceId} />
                  </FormField>
                  <FormField name="urgency" label="Urgency">
                    <Select options={choices(URGENCIES)} />
                  </FormField>
                </div>
                <FormList name="lines" add="Add service" most={MOST_LINES} fresh={() => ({})}>
                  {(at, remove) => (
                    <fieldset className="cb-entry">
                      <legend>Service {at + 1}</legend>
                      <div className="cb-pair">
                        <FormField name={[at, 'code']} label="Code" check={matches(/^\s*[A-Za-z0-9.-]{1,20}\s*$/, 'Write a code from the list of procedures.')}>
                          <Input autoComplete="off" autoCapitalize="characters" spellCheck={false} maxLength={20} />
                        </FormField>
                        <FormField name={[at, 'units']} label="Units" check={(value) => (typeof value === 'number' ? undefined : 'Write a number.')}>
                          <InputNumber min={1} max={999} precision={0} />
                        </FormField>
                      </div>
                      <div className="cb-pair">
                        <FormField name={[at, 'firstDay']} label="From" check={filled('the first day')}>
                          <DayInput />
                        </FormField>
                        <FormField name={[at, 'lastDay']} label="Last day" check={filled('the last day')}>
                          <DayInput />
                        </FormField>
                      </div>
                      {at > 0 ? remove : null}
                    </fieldset>
                  )}
                </FormList>
              </FormPage>
            ) : (
              <StateView kind="empty" title="No coverage is in use">
                <p>Add a coverage on the page of the patient first. There is no payer to ask.</p>
              </StateView>
            )}
          </>
        )
      }}
    </PatientPart>
  )
}
