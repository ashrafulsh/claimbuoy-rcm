import { useQueryClient } from '@tanstack/react-query'
import type { ReactNode } from 'react'
import { getGetPatientQueryKey, getListCoveragesQueryKey, useGetPatient, useListCoverages, type Patient, type PatientCoverages } from '../../target/generated/billing'
import { isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { useSession } from '../session/session'
import { StateView } from '../ui'

export interface KnownPatient {
  patient: Patient
  coverages: PatientCoverages | undefined
}

interface Tools {
  newer: () => Promise<KnownPatient>
  changed: (saved?: Patient) => void
}

export function PatientPart({ id, children }: { id: string; children: (known: KnownPatient, tools: Tools) => ReactNode }) {
  const client = useQueryClient()
  const patient = useGetPatient<Patient, Error>(id)
  const seesCoverages = useSession().may('coverage.read')
  const coverages = useListCoverages<PatientCoverages, Error>(id, { query: { enabled: seesCoverages } })

  async function newer() {
    const [{ data }, list] = await Promise.all([
      patient.refetch({ throwOnError: true }),
      seesCoverages ? coverages.refetch({ throwOnError: true }).then((read) => read.data) : undefined,
    ])
    if (!data) throw new Error('This patient could not be read.')
    return { patient: data, coverages: list }
  }

  function changed(saved?: Patient) {
    if (saved) client.setQueryData(getGetPatientQueryKey(id), saved)
    else void client.invalidateQueries({ queryKey: getListCoveragesQueryKey(id) })
  }

  if (patient.isPending || (seesCoverages && coverages.isPending)) return <StateView kind="loading" shape="form" label="Loading the patient" />
  if (patient.data && (coverages.data || !seesCoverages)) return children({ patient: patient.data, coverages: coverages.data }, { newer, changed })
  const failed = patient.data ? coverages : patient
  const failure = failed.error ?? new Error('Try again in a moment.')
  return isMissing(failure) ? (
    <EntryNotFound what="patient" list="the look-up of patients" />
  ) : (
    <StateView kind="error" title="This patient could not be loaded" failure={failure} onRetry={failed.refetch} />
  )
}
