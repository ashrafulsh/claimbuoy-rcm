import { useState } from 'react'
import { loadPlannedVisits, type PlannedVisitsLoaded } from '../../target/generated/billing'
import { BadRows, FileStep } from '../setup/FileStep'
import { ButtonLink, PageHeader } from '../ui'

export function LoadVisitsPage() {
  const [loaded, setLoaded] = useState<PlannedVisitsLoaded>()
  return (
    <>
      <PageHeader title="Load planned visits" action={<ButtonLink to="/eligibility">Planned visits</ButtonLink>}>
        <span>Each row is a patient and a day. The coverage that pays first on that day is taken. A visit that is planned already is not planned twice.</span>
      </PageHeader>
      {loaded ? (
        <section role="status">
          <h2>{loaded.planned === 1 ? '1 visit planned' : `${String(loaded.planned)} visits planned`}</h2>
          <p>
            {loaded.known} of {loaded.rows} rows were planned before, {loaded.refused} were not taken.
          </p>
        </section>
      ) : null}
      {loaded && loaded.badRows.length > 0 ? <BadRows rows={loaded.badRows} next="Only these rows were not planned. Repair them and load the file again." /> : null}
      <FileStep
        isFirst={!loaded}
        header="practice,patient_number,visit_date"
        limit="up to 5,000 rows"
        running="Loading"
        onLoad={async (file) => {
          setLoaded(undefined)
          setLoaded(await loadPlannedVisits(file))
        }}
      />
    </>
  )
}
