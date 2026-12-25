import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useParams } from 'react-router'
import {
  changePartner,
  getGetPartnerQueryKey,
  getListPartnersQueryKey,
  testPartner,
  useGetPartner,
  type Partner,
  type PartnerChange,
  type PartnerTest,
} from '../../target/generated/edi'
import { asRead, isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { ActionButton, FormField, FormPage, PageHeader, Select, StateView, StatusTag, When } from '../ui'
import { PartnerFields } from './PartnerFields'
import { PARTNER_STATES } from './words'

const STATES = [
  { value: 'ACTIVE', label: 'In use' },
  { value: 'INACTIVE', label: 'Paused, no file is fetched or sent' },
]

const valuesOf = ({ name, payerIds, senderId, receiverId, address, pollSeconds, status }: Partner): PartnerChange => ({ name, payerIds, senderId, receiverId, address, pollSeconds, status })

function Contact({ partner, mayTest }: { partner: Partner; mayTest: boolean }) {
  const [tested, setTested] = useState<PartnerTest>()
  return (
    <section>
      <h2>Contact</h2>
      <dl className="cb-facts">
        <dt>Last contact</dt>
        <dd>{partner.lastContactAt ? <When at={partner.lastContactAt} /> : 'None yet'}</dd>
        <dt>Trouble since then</dt>
        <dd>{partner.trouble ?? 'None'}</dd>
      </dl>
      {mayTest ? (
        <>
          <ActionButton
            action="Test"
            running="Asking the partner"
            onAct={async () => {
              setTested(undefined)
              setTested(await testPartner(partner.id))
            }}
          />
          <p role="status" className={tested && !tested.reached ? 'cb-danger' : undefined}>
            {tested ? (tested.reached ? `Reached in ${String(tested.milliseconds)} ms.` : `Not reached: ${tested.trouble ?? 'no reason given'}.`) : ''}
          </p>
        </>
      ) : null}
    </section>
  )
}

export function PartnerPage() {
  const { id = '' } = useParams()
  const { may } = useSession()
  const client = useQueryClient()
  const { data: partner, error, isPending, refetch } = useGetPartner<Partner, Error>(id)
  if (isPending) return <StateView kind="loading" shape="form" label="Loading the partner" />
  if (!partner) {
    return isMissing(error) ? (
      <EntryNotFound what="partner" list="the list of partners" />
    ) : (
      <StateView kind="error" title="This partner could not be loaded" failure={error} onRetry={refetch} />
    )
  }
  const writes = may('edi.partner.write')
  return (
    <>
      <PageHeader title={partner.name}>
        <p className="cb-facts-line">
          <StatusTag state={partner.status} states={PARTNER_STATES} />
          <span>{partner.receiverId}</span>
        </p>
      </PageHeader>
      <Contact partner={partner} mayTest={writes} />
      <section>
        <h2>Partner</h2>
        {writes ? (
          <FormPage<PartnerChange>
            submit="Save partner"
            saved="Partner saved"
            initial={valuesOf(partner)}
            version={partner.version}
            onSave={async ({ secret, ...values }, version) => {
              const saved = await changePartner(id, { ...values, payerIds: values.payerIds ?? partner.payerIds, ...(secret ? { secret } : {}) }, asRead(version))
              client.setQueryData(getGetPartnerQueryKey(id), saved)
              void client.invalidateQueries({ queryKey: getListPartnersQueryKey() })
              return saved.version
            }}
            onLoadNewer={async () => {
              const { data: read } = await refetch({ throwOnError: true })
              if (!read) throw new Error('This partner could not be read.')
              return { values: valuesOf(read), version: read.version }
            }}
          >
            <PartnerFields isNew={false} />
            <FormField name="status" label="State">
              <Select options={STATES} />
            </FormField>
          </FormPage>
        ) : (
          <dl className="cb-facts">
            <dt>Address of our mailbox</dt>
            <dd>{partner.address}</dd>
            <dt>Our id in the envelope</dt>
            <dd>{partner.senderId}</dd>
            <dt>Looks into the mailbox</dt>
            <dd>every {partner.pollSeconds} seconds</dd>
          </dl>
        )}
      </section>
    </>
  )
}
