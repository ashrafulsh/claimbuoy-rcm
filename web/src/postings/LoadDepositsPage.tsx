import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { getListDepositsQueryKey, loadDeposits, type DepositsLoaded } from '../../target/generated/ledger'
import { ClientChoice, useClientOfPage } from '../session/ClientOfPage'
import { BadRows, FileStep } from '../setup/FileStep'
import { ButtonLink, PageHeader } from '../ui'

export function LoadDepositsPage() {
  const cache = useQueryClient()
  const client = useClientOfPage()
  const [loaded, setLoaded] = useState<DepositsLoaded>()
  const isKept = loaded?.badRows.length === 0
  return (
    <>
      <PageHeader title="Load deposits" action={<ButtonLink to="/posting/deposits">Deposits</ButtonLink>}>
        <span>Each row is a day, an amount and the number the bank shows. A deposit that is known already is not added twice.</span>
      </PageHeader>
      <ClientChoice
        id="deposits-client"
        client={client}
        onChange={() => {
          setLoaded(undefined)
        }}
      />
      {loaded && isKept ? (
        <section role="status">
          <h2>{loaded.added === 1 ? '1 deposit added' : `${String(loaded.added)} deposits added`}</h2>
          <p>
            {loaded.matched} of them found their payment. {loaded.known} of {loaded.rows} rows were known before.
          </p>
        </section>
      ) : null}
      {loaded && !isKept ? <BadRows rows={loaded.badRows} /> : null}
      <FileStep
        isFirst={!loaded}
        header="date,amount,reference"
        limit="up to 5,000 rows"
        running="Loading"
        onLoad={async (file) => {
          setLoaded(undefined)
          setLoaded(await loadDeposits({ practiceId: client.practice?.id ?? '' }, file))
          void cache.invalidateQueries({ queryKey: getListDepositsQueryKey().slice(0, 1) })
        }}
      />
    </>
  )
}
