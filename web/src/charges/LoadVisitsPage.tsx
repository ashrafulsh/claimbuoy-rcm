import { useState } from 'react'
import { loadEncounters, type EncountersLoaded } from '../../target/generated/billing'
import { BadRows, FileStep } from '../setup/FileStep'
import { ButtonLink, PageHeader } from '../ui'

export function LoadVisitsPage() {
  const [loaded, setLoaded] = useState<EncountersLoaded>()
  return (
    <>
      <PageHeader title="Load visits" action={<ButtonLink to="/encounters">Visits</ButtonLink>}>
        <span>Each row is a line. The rows of one patient, provider and day become one open visit. A visit that a file brought before is left as it is.</span>
      </PageHeader>
      {loaded ? (
        <section role="status">
          <h2>{loaded.added === 1 ? '1 visit added' : `${String(loaded.added)} visits added`}</h2>
          <p>
            {loaded.rows} rows were read. Visits that were there before: {loaded.known}. Visits that were not taken: {loaded.refused}.
          </p>
        </section>
      ) : null}
      {loaded && loaded.badRows.length > 0 ? <BadRows rows={loaded.badRows} next="No line of a visit with such a row was taken. Repair the rows and load the file again." /> : null}
      <FileStep
        isFirst={!loaded}
        header="practice,patient_number,provider_npi,service_date,diagnoses,code,modifiers,units,charge"
        limit="up to 5,000 rows"
        running="Loading"
        onLoad={async (file) => {
          setLoaded(undefined)
          setLoaded(await loadEncounters(file))
        }}
      />
    </>
  )
}
