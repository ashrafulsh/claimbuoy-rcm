import { useId, useState } from 'react'
import {
  useListClaimCandidates,
  useListOriginals,
  type ClaimCandidate,
  type ClaimCandidates,
  type FileClaim,
  type OriginalChoices,
  type OwnClaim,
  type OwnLine,
  type SolveAction,
  type SolveRequest,
} from '../../target/generated/ledger'
import { ActionButton, Amount, ConfirmAction, FormField, FormPage, Input, MoneyInput, Select, showMoney, useField, useSettled, useSettings } from '../ui'

const SHORTEST_NOTE = 10
const LONGEST_NOTE = 500
const LONGEST_NUMBER = 20
const PARTS = [
  ['paidCents', 'Paid'],
  ['contractCents', 'Contract write-down'],
  ['governmentCents', 'Government reduction'],
  ['patientCents', 'Patient owes'],
] as const

type Solve = (request: SolveRequest) => Promise<unknown>
type Parts = Partial<Record<(typeof PARTS)[number][0], number>>

const nameOf = (line: OwnLine) => `Line ${String(line.lineNo)}: ${[line.code, ...line.modifiers].join(' ')}`

function ChooseClaim({ id, solve }: { id: string; solve: Solve }) {
  const { locale } = useSettings()
  const field = useId()
  const [typed, setTyped] = useState('')
  const [chosen, setChosen] = useState<ClaimCandidate>()
  const number = useSettled(typed.trim())
  const { data, error, isFetching } = useListClaimCandidates<ClaimCandidates, Error>(id, number ? { number } : {})
  const items = data?.items ?? []
  const shown = chosen && !items.some((one) => one.id === chosen.id) ? [chosen, ...items] : items
  const labelOf = (one: ClaimCandidate) =>
    [one.number ?? 'no number', `patient ${one.patientNumber}`, one.serviceDate, `${showMoney(one.openCents, locale)} open of ${showMoney(one.chargeCents, locale)}`].filter(Boolean).join(', ')
  return (
    <section>
      <h2>Choose the claim</h2>
      <p>The list starts with claims to this payer that have the same charge. Type the start of a claim number to find others.</p>
      <div className="cb-field cb-form">
        <label htmlFor={field}>Claim</label>
        <Select
          id={field}
          showSearch={{ filterOption: false, onSearch: (text) => { setTyped(text.slice(0, LONGEST_NUMBER)) } }}
          value={chosen?.id ?? null}
          loading={isFetching}
          notFoundContent={isFetching ? 'Looking' : 'No claim found'}
          options={shown.map((one) => ({ value: one.id, label: labelOf(one) }))}
          onChange={(wanted) => {
            setChosen(shown.find((one) => one.id === wanted))
          }}
        />
      </div>
      {error ? <p role="alert">{error.message}</p> : null}
      <ActionButton action="Use this claim" running="Booking" disabled={!chosen} onAct={() => solve({ action: 'CHOOSE_CLAIM', ...(chosen ? { claimId: chosen.id } : {}) })} />
    </section>
  )
}

function ChooseOriginal({ id, solve }: { id: string; solve: Solve }) {
  const { locale } = useSettings()
  const field = useId()
  const [chosen, setChosen] = useState<string>()
  const { data, error, isFetching } = useListOriginals<OriginalChoices, Error>(id)
  const items = data?.items ?? []
  return (
    <section>
      <h2>Choose the payment that is taken back</h2>
      <p>The list has the payments of the same amount for this claim, the last one first.</p>
      <div className="cb-field cb-form">
        <label htmlFor={field}>Payment</label>
        <Select
          id={field}
          value={chosen ?? null}
          loading={isFetching}
          notFoundContent={isFetching ? 'Looking' : 'No payment fits'}
          options={items.map((one) => ({
            value: one.id,
            label: [one.trace, one.paymentDate, showMoney(one.paidCents, locale), ...(one.waiting ? ['waits for a person itself'] : [])].join(', '),
          }))}
          onChange={setChosen}
        />
      </div>
      {error ? <p role="alert">{error.message}</p> : null}
      <ActionButton action="Take this payment back" running="Booking" disabled={!chosen} onAct={() => solve({ action: 'CHOOSE_ORIGINAL', ...(chosen ? { originalId: chosen } : {}) })} />
    </section>
  )
}

function ChooseLines({ file, claim, solve }: { file: FileClaim; claim: OwnClaim; solve: Solve }) {
  const { locale } = useSettings()
  const options = claim.lines.map((line) => ({ value: line.id, label: `${nameOf(line)}, ${showMoney(line.chargeCents, locale)}` }))
  return (
    <section>
      <h2>Say which line is which</h2>
      <FormPage<{ lines: { claimLineId?: string }[] }>
        submit="Use these lines"
        saved=""
        refused="Not booked"
        initial={{ lines: file.lines.map(() => ({})) }}
        onSave={({ lines }) => solve({ action: 'CHOOSE_LINES', lines: lines.map(({ claimLineId = '' }, at) => ({ claimLineId, fileLine: at + 1 })) })}
      >
        {file.lines.map((line, at) => (
          <FormField
            key={at}
            name={['lines', at, 'claimLineId']}
            label={`Line ${String(line.lineNumber)} of the file: ${[line.code, ...line.modifiers].join(' ')}, ${showMoney(line.chargeCents, locale)}`}
            check={(value) => (value ? undefined : 'Choose the line.')}
          >
            <Select options={options} />
          </FormField>
        ))}
      </FormPage>
    </section>
  )
}

function Rest({ file }: { file: FileClaim }) {
  const lines = (useField(['lines']) ?? []) as (Parts | undefined)[]
  const paid = lines.reduce((sum, line) => sum + (line?.paidCents ?? 0), 0)
  return (
    <p aria-live="polite">
      Paid parts <Amount cents={paid} /> of <Amount cents={file.paidCents} />
      {paid === file.paidCents ? '' : ', they have to be equal'}
    </p>
  )
}

function ByHand({ file, claim, solve }: { file: FileClaim; claim: OwnClaim; solve: Solve }) {
  return (
    <section>
      <h2>Post by hand</h2>
      <p>The paid parts add up to the payment of the file. If you give up more than the file does, a second person has to agree.</p>
      <FormPage<{ lines: Parts[]; note: string }>
        submit="Post by hand"
        saved=""
        refused="Not booked"
        initial={{ lines: claim.lines.map(({ file: parts }) => parts ?? {}) }}
        onSave={({ lines, note }) =>
          solve({
            action: 'POST_BY_HAND',
            note: note.trim(),
            lines: claim.lines.map(({ id }, at) => ({ claimLineId: id, ...Object.fromEntries(PARTS.map(([part]) => [part, lines[at]?.[part] ?? 0])) })),
          })
        }
      >
        {claim.lines.map((line, at) => (
          <fieldset key={line.id} className="cb-entry">
            <legend>{nameOf(line)}</legend>
            <p>
              <Amount cents={line.openCents} /> open of <Amount cents={line.chargeCents} />
            </p>
            <div className="cb-pair">
              {PARTS.map(([part, label]) => (
                <FormField key={part} name={['lines', at, part]} label={label}>
                  <MoneyInput signed={file.paidCents < 0 || file.status === '22'} />
                </FormField>
              ))}
            </div>
          </fieldset>
        ))}
        <Rest file={file} />
        <FormField
          name="note"
          label="Note, kept with the change"
          check={(value) => (typeof value === 'string' && value.trim().length >= SHORTEST_NOTE ? undefined : `Write at least ${String(SHORTEST_NOTE)} characters.`)}
        >
          <Input maxLength={LONGEST_NOTE} />
        </FormField>
      </FormPage>
    </section>
  )
}

interface WaysProps {
  id: string
  actions: SolveAction[]
  file: FileClaim
  claim: OwnClaim | undefined
  solve: Solve
}

export function Ways({ id, actions, file, claim, solve }: WaysProps) {
  const has = (action: SolveAction) => actions.includes(action)
  return (
    <>
      {has('CHOOSE_CLAIM') ? <ChooseClaim id={id} solve={solve} /> : null}
      {has('CHOOSE_ORIGINAL') ? <ChooseOriginal id={id} solve={solve} /> : null}
      {has('CHOOSE_LINES') && claim ? <ChooseLines file={file} claim={claim} solve={solve} /> : null}
      {has('POST_BY_HAND') && claim ? <ByHand file={file} claim={claim} solve={solve} /> : null}
      {has('RETRY') || has('ACCEPT_OVERPAYMENT') || has('ACCEPT_TAKEBACK') || has('DISMISS') ? (
        <section className="cb-form-end" aria-label="Decide">
          {has('RETRY') ? <ActionButton action="Try again" running="Trying" onAct={() => solve({ action: 'RETRY' })} /> : null}
          {has('ACCEPT_OVERPAYMENT') ? (
            <ConfirmAction
              action="Accept the overpayment"
              object={file.pcn}
              effect="Only the payment is booked to the claim, without its adjustments. The claim is then below zero, and that shows as money the payer may take back."
              onConfirm={() => solve({ action: 'ACCEPT_OVERPAYMENT' })}
            />
          ) : null}
          {has('ACCEPT_TAKEBACK') ? (
            <ConfirmAction
              action="Accept the takeback"
              object={file.pcn}
              effect="Use this when the payment that is taken back will never be found, for example because it is older than ClaimBuoy. A second person has to agree, and then the amount is a cost."
              askReason
              onConfirm={(note) => solve({ action: 'ACCEPT_TAKEBACK', note })}
            />
          ) : null}
          {has('DISMISS') ? (
            <ConfirmAction
              action="Dismiss"
              object={file.pcn}
              effect="The payer paid nothing for this claim, and nothing of it is booked, now or later. This cannot be undone."
              askReason
              onConfirm={(note) => solve({ action: 'DISMISS', note })}
            />
          ) : null}
        </section>
      ) : null}
    </>
  )
}
