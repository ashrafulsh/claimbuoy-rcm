import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useEffect, useEffectEvent, useMemo } from 'react'
import { noteEncounter, type EncounterNotes } from '../../target/generated/billing'
import { filled, matches, picked } from '../admin/fields'
import { ProviderChoice } from '../setup/ProviderChoice'
import { asFailure, DayInput, FormField, FormList, Input, InputNumber, MoneyInput, Select, StateView, useField, useFill, useSettled } from '../ui'
import { DiagnosesInput, ProcedureInput } from './CodeInputs'
import { codeFault, modifierFault, noteText, pointerFault, pricedBy, questionOf, type LineValues, type Question, type VisitValues } from './words'

const MOST_LINES = 50

export function VisitFacts({ practiceId, known }: { practiceId: string; known?: { id: string; name: string } }) {
  return (
    <div className="cb-pair">
      <FormField name="serviceDate" label="Date of service" check={filled('the date of service')}>
        <DayInput />
      </FormField>
      <FormField name="placeOfService" label="Place of service" check={matches(/^\s*[A-Za-z0-9]{2}\s*$/, 'Write the 2 signs, such as 11 for an office.')}>
        <Input autoComplete="off" maxLength={2} className="cb-short" />
      </FormField>
      <FormField name="providerId" label="Who gave the service" check={picked('the provider')}>
        <ProviderChoice practiceId={practiceId} {...(known ? { known } : {})} />
      </FormField>
    </div>
  )
}

function useVisit(): Partial<VisitValues> {
  const serviceDate = useField(['serviceDate']) as string | undefined
  const placeOfService = useField(['placeOfService']) as string | undefined
  const providerId = useField(['providerId']) as string | undefined
  const diagnoses = useField(['diagnoses']) as string[] | undefined
  const lines = useField(['lines']) as LineValues[] | undefined
  return useMemo(
    () => ({
      ...(serviceDate ? { serviceDate } : {}),
      ...(placeOfService ? { placeOfService } : {}),
      ...(providerId ? { providerId } : {}),
      ...(diagnoses ? { diagnoses } : {}),
      ...(lines ? { lines } : {}),
    }),
    [serviceDate, placeOfService, providerId, diagnoses, lines],
  )
}

function useNotes(patientId: string, question: Question | undefined) {
  return useQuery<{ answer: EncounterNotes; question: Question }>({
    queryKey: ['encounter-notes', patientId, JSON.stringify(question)],
    queryFn: async () => {
      if (!question) throw new Error('Nothing to ask')
      return { question, answer: await noteEncounter({ patientId, content: question.content }) }
    },
    enabled: Boolean(question),
    placeholderData: keepPreviousData,
  })
}

function usePrices(visit: Partial<VisitValues>, answered: { answer: EncounterNotes; question: Question } | undefined) {
  const { read, write } = useFill()
  const forget = useEffectEvent(() => {
    const lines = (read(['lines']) as (LineValues | undefined)[] | undefined) ?? []
    lines.forEach((line, at) => {
      if (line?.listedCents === undefined || line.listedFor === pricedBy(visit, line)) return
      if (line.chargeCents === line.listedCents) write(['lines', at, 'chargeCents'], undefined)
      write(['lines', at, 'listedCents'], undefined)
    })
  })
  const take = useEffectEvent(() => {
    if (!answered) return
    const { answer, question } = answered
    for (const { place, cents } of answer.prices) {
      const at = question.places[place]
      const now = at === undefined ? undefined : (read(['lines', at]) as LineValues | undefined)
      const pricedFor = question.pricedBy[place]
      if (at === undefined || !now || pricedBy(visit, now) !== pricedFor) continue
      if (now.chargeCents === undefined || now.chargeCents === now.listedCents) write(['lines', at, 'chargeCents'], cents)
      write(['lines', at, 'listedCents'], cents)
      write(['lines', at, 'listedFor'], pricedFor)
    }
  })
  useEffect(() => {
    forget()
  }, [visit])
  useEffect(() => {
    take()
  }, [answered])
}

export function VisitNotes({ patientId }: { patientId: string }) {
  const visit = useVisit()
  const question = questionOf(useSettled(visit))
  const { data, error, isPlaceholderData, refetch } = useNotes(patientId, question)
  usePrices(visit, isPlaceholderData ? undefined : data)
  const notes = (data?.answer.notes ?? []).flatMap((note) => {
    const isOfADiagnosis = note.kind === 'DIAGNOSIS_NOT_VALID'
    const at = isOfADiagnosis ? undefined : data?.question.places[note.place]
    if (note.kind === 'NOTHING_CHARGED' && at !== undefined && data?.question.uncharged.includes(at)) return []
    return [{ where: at === undefined ? 'Visit' : `Line ${String(at + 1)}`, text: noteText(note) }]
  })
  return (
    <aside className="cb-notes" aria-label="Notes">
      <h2>Notes</h2>
      {error ? <StateView kind="error" title="The notes could not be read" failure={asFailure(error)} onRetry={refetch} /> : null}
      <div aria-live="polite">
        {data ? <p>{data.answer.payerName ? `${data.answer.payerName} pays first on this date.` : 'No coverage on this date. The patient pays.'}</p> : <p>Write the visit, and what stands out is said here.</p>}
        {data && notes.length === 0 ? <p>Nothing stands out.</p> : null}
        <dl>
          {notes.map(({ where, text }, place) => (
            <div key={place}>
              <dt>{where}</dt>
              <dd>{text}</dd>
            </div>
          ))}
        </dl>
      </div>
    </aside>
  )
}

export function VisitLines() {
  const day = (useField(['serviceDate']) as string | undefined) ?? ''
  const providerId = (useField(['providerId']) as string | undefined) ?? ''
  const diagnoses = (useField(['diagnoses']) as string[] | undefined) ?? []
  const options = diagnoses.map((code, place) => ({ value: code, label: `${String(place + 1)}  ${code}` }))
  const [first] = diagnoses
  return (
    <>
      <FormField name="diagnoses" label="Diagnoses, the main one first">
        <DiagnosesInput day={day} />
      </FormField>
      <h2>Lines</h2>
      <p>Enter goes to the next line and adds one after the last. The charge comes from the price list of the practice, you can type another one.</p>
      <FormList name="lines" add="Add line" most={MOST_LINES} enterAdds className="cb-lines" fresh={() => ({ units: 1, pointers: first ? [first] : [] })}>
        {(at, remove) => (
          <div role="group" aria-label={`Line ${String(at + 1)}`} className="cb-line">
            <FormField name={[at, 'code']} label="Code" check={codeFault}>
              <ProcedureInput day={day} providerId={providerId} />
            </FormField>
            <FormField name={[at, 'modifiers']} label="Modifiers" check={modifierFault}>
              <Input autoComplete="off" maxLength={20} />
            </FormField>
            <FormField name={[at, 'units']} label="Units" check={(value) => (typeof value === 'number' ? undefined : 'Write a number.')}>
              <InputNumber min={1} max={9999} precision={0} />
            </FormField>
            <FormField name={[at, 'chargeCents']} label="Charge" check={(value) => (typeof value === 'number' ? undefined : 'Write an amount.')}>
              <MoneyInput />
            </FormField>
            <FormField name={[at, 'pointers']} label="Because of" check={(value) => pointerFault(value, diagnoses)}>
              <Select mode="multiple" options={options} optionFilterProp="label" labelRender={({ value }) => String(diagnoses.indexOf(String(value)) + 1 || value)} notFoundContent="Write the diagnoses first" />
            </FormField>
            <div className="cb-line-end">{remove}</div>
          </div>
        )}
      </FormList>
    </>
  )
}
