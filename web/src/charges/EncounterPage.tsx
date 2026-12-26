import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, type ReactNode } from 'react'
import { Link, useLocation, useParams } from 'react-router'
import {
  approveEncounterVoid,
  finalizeEncounter,
  getGetEncounterQueryKey,
  getGetEncounterScrubQueryKey,
  saveEncounter,
  useGetEncounter,
  voidEncounter,
  type Encounter,
  type KeptChargeLine,
} from '../../target/generated/billing'
import { asRead, isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { VisitBalance } from '../ledger/VisitBalance'
import { useSession } from '../session/session'
import { ActionButton, Amount, ButtonLink, ConfirmAction, DataTable, FormPage, PageHeader, Segmented, StateView, StatusTag, useAddress, When, type Column } from '../ui'
import { ClaimCheck } from './ClaimCheck'
import { VisitFacts, VisitLines, VisitNotes } from './VisitForm'
import { contentOf, shownState, valuesOf, VISIT_STATES, type VisitValues } from './words'

type Placed = KeptChargeLine & { place: number }

function linesOf(diagnoses: string[]): Column<Placed>[] {
  return [
    { name: 'place', title: 'Line', type: 'text', width: 70, value: ({ place }) => String(place) },
    { name: 'code', title: 'Code', type: 'text', width: 120, value: ({ code }) => code },
    { name: 'modifiers', title: 'Modifiers', type: 'text', width: 120, value: ({ modifiers }) => modifiers.join(' ') },
    { name: 'units', title: 'Units', type: 'number', unit: '', width: 90, value: ({ units }) => units },
    { name: 'charge', title: 'Charge', type: 'amount', value: ({ chargeCents }) => chargeCents },
    { name: 'why', title: 'Because of', type: 'text', width: 200, value: ({ pointers }) => pointers.map((place) => diagnoses[place - 1]).join(', ') },
    { name: 'price', title: 'Price', type: 'text', width: 160, value: ({ priceChanged }) => (priceChanged ? 'Typed over the list' : '') },
    { name: 'authorized', title: 'Authorization', type: 'text', width: 150, value: ({ authorized }) => (authorized ? 'Uses its units' : '') },
  ]
}

function Editor({ visit, changed, newer }: { visit: Encounter; changed: () => Promise<unknown>; newer: () => Promise<Encounter> }) {
  const own = useRef(visit.version)
  const { hash, key } = useLocation()
  useEffect(() => {
    if (hash) document.getElementById(hash.slice(1))?.focus()
  }, [hash, key])

  async function save(values: VisitValues, version: number) {
    const saved = await saveEncounter(visit.id, contentOf(values), asRead(Math.max(version, own.current)))
    own.current = saved.version
    return saved.version
  }

  return (
    <div className="cb-visit">
      <FormPage<VisitValues>
        submit="Save"
        saved="Visit saved"
        initial={valuesOf(visit)}
        version={visit.version}
        onSave={async (values, version) => {
          const saved = await save(values, version)
          await changed()
          return saved
        }}
        other={{
          action: 'Save and finalize',
          onSave: async (values, version) => {
            await finalizeEncounter(visit.id, asRead(await save(values, version)))
            await changed()
          },
        }}
        onLoadNewer={async () => {
          const read = await newer()
          own.current = read.version
          return { values: valuesOf(read), version: read.version }
        }}
      >
        <VisitFacts practiceId={visit.practiceId} known={{ id: visit.providerId, name: visit.providerName }} />
        <div className="cb-visit-body">
          <div>
            <VisitLines />
          </div>
          <VisitNotes patientId={visit.patientId} />
        </div>
      </FormPage>
    </div>
  )
}

function Void({ visit, changed }: { visit: Encounter; changed: () => Promise<unknown> }) {
  const { may } = useSession()
  const { id, version, voiding } = visit
  if (voiding) {
    return (
      <section>
        <h2>Asked to take back</h2>
        <p dir="auto">{voiding.reason}</p>
        {voiding.askedByMe ? <p>Another billing manager has to agree. You asked for it yourself.</p> : null}
        {!voiding.askedByMe && may('encounter.void.approve') ? (
          <ActionButton
            action="Agree and take back"
            running="Taking it back"
            onAct={async () => {
              await approveEncounterVoid(id, asRead(version))
              await changed()
            }}
          />
        ) : null}
      </section>
    )
  }
  if (!may('encounter.void.write')) return null
  return (
    <section>
      <h2>Was it wrong?</h2>
      <p>Take it back, then write it again.</p>
      <ConfirmAction
        action="Take back visit"
        object={visit.patientNumber}
        effect="All charges of this visit go away and the units of authorizations come back. After the day it was made final, a second person has to agree."
        askReason
        onConfirm={async (reason) => {
          await voidEncounter(id, { reason }, asRead(version))
          await changed()
        }}
      />
    </section>
  )
}

function Final({ visit, changed, check }: { visit: Encounter; changed: () => Promise<unknown>; check: ReactNode }) {
  const { may } = useSession()
  const { state, lines, diagnoses, selfPay, voiding } = visit
  const facts: [string, ReactNode][] = [
    ['Date of service', <When key="day" at={visit.serviceDate} />],
    ['Place of service', visit.placeOfService],
    ['Who gave the service', visit.providerName],
    ['Diagnoses', diagnoses.join(', ') || 'None'],
    ['Charge in all', <Amount key="sum" cents={lines.reduce((sum, { chargeCents }) => sum + chargeCents, 0)} />],
    ...(state === 'OPEN' ? [] : ([['Who pays', selfPay ? 'The patient, there was no coverage' : 'The payer first']] as [string, ReactNode][])),
    ...(visit.finalizedAt ? ([['Made final', <When key="final" at={visit.finalizedAt} />]] as [string, ReactNode][]) : []),
    ...(state === 'VOIDED' && voiding ? ([['Taken back because', voiding.reason]] as [string, ReactNode][]) : []),
  ]
  return (
    <>
      <dl className="cb-facts">
        {facts.map(([name, value]) => (
          <div key={name} className="cb-fact">
            <dt>{name}</dt>
            <dd dir="auto">{value}</dd>
          </div>
        ))}
      </dl>
      <DataTable
        name="visit-lines"
        label="Lines"
        answer={{ data: lines.map((line, at) => ({ ...line, place: at + 1 })), error: null, isPending: false, dataUpdatedAt: 0, refetch: () => undefined }}
        columns={linesOf(diagnoses)}
        rowId={({ id }) => id}
        empty={{ title: 'No line yet' }}
      />
      {check}
      {state === 'FINALIZED' ? (
        <>
          {may('encounter.write') ? (
            <section>
              <h2>Something is missing?</h2>
              <p>A final visit is not opened again. What was missing on it becomes a visit of its own.</p>
              <ButtonLink to={`/patients/${visit.patientId}/encounters/new?parent=${visit.id}`}>Add a late charge</ButtonLink>
            </section>
          ) : null}
          <Void visit={visit} changed={changed} />
        </>
      ) : null}
    </>
  )
}

export function EncounterPage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const { read, change } = useAddress()
  const client = useQueryClient()
  const { data: visit, error, isPending, refetch } = useGetEncounter<Encounter, Error>(id)
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the visit" />
  if (!visit) {
    return isMissing(error) ? <EntryNotFound what="visit" list="the visits" /> : <StateView kind="error" title="This visit could not be loaded" failure={error} onRetry={refetch} />
  }
  const changed = () => Promise.all([getGetEncounterQueryKey(id), getGetEncounterScrubQueryKey(id)].map((queryKey) => client.invalidateQueries({ queryKey })))
  const hasBalance = visit.state !== 'OPEN' && may('posting.read')
  const part = hasBalance && read('part') === 'balance' ? 'balance' : 'visit'
  const check = may('scrub.finding.read') ? <ClaimCheck visit={visit} /> : null
  return (
    <>
      <PageHeader title={`Visit of ${visit.firstName} ${visit.lastName}`} action={visit.parentId ? <ButtonLink to={`/encounters/${visit.parentId}`}>First visit</ButtonLink> : undefined}>
        <p className="cb-facts-line">
          <StatusTag state={shownState({ state: visit.state, voidAsked: visit.state === 'FINALIZED' && Boolean(visit.voiding) })} states={VISIT_STATES} />
          <Link to={`/patients/${visit.patientId}`}>{visit.patientNumber}</Link>
          <When at={visit.serviceDate} />
          {visit.parentId ? <span>Late charge</span> : null}
        </p>
      </PageHeader>
      {visit.state === 'OPEN' && may('encounter.write') ? (
        <>
          <Editor
            key={visit.id}
            visit={visit}
            changed={changed}
            newer={async () => {
              const { data } = await refetch({ throwOnError: true })
              if (!data) throw new Error('This visit could not be read.')
              return data
            }}
          />
          {check}
        </>
      ) : (
        <>
          {hasBalance ? (
            <Segmented
              aria-label="Part of the visit"
              className="cb-tabs"
              value={part}
              options={[
                { value: 'visit', label: 'Visit' },
                { value: 'balance', label: 'Balance' },
              ]}
              onChange={(value) => {
                change({ part: value === 'balance' ? value : undefined })
              }}
            />
          ) : null}
          {part === 'balance' ? <VisitBalance practiceId={visit.practiceId} encounterId={visit.id} /> : <Final visit={visit} changed={changed} check={check} />}
        </>
      )}
    </>
  )
}
