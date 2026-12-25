import { useQueryClient } from '@tanstack/react-query'
import type { ReactNode } from 'react'
import {
  getGetPayerQueryKey,
  getListPayerRulesQueryKey,
  getListPayersQueryKey,
  useGetPayer,
  useListPayerRules,
  type Payer,
  type PayerRule,
  type PayerRuleList,
} from '../../target/generated/billing'
import { isMissing } from '../admin/fields'
import { EntryNotFound } from '../session/access'
import { StateView } from '../ui'

export interface KnownPayer {
  payer: Payer
  rules: PayerRule[]
}

export function usePayer(id: string) {
  const client = useQueryClient()
  const payer = useGetPayer<Payer, Error>(id)
  const rules = useListPayerRules<PayerRuleList, Error>(id)

  async function newer(): Promise<KnownPayer> {
    const [{ data }, { data: list }] = await Promise.all([payer.refetch({ throwOnError: true }), rules.refetch({ throwOnError: true })])
    if (!data || !list) throw new Error('This payer could not be read.')
    return { payer: data, rules: list.items }
  }

  function changed(saved?: Payer) {
    if (saved) client.setQueryData(getGetPayerQueryKey(id), saved)
    else void client.invalidateQueries({ queryKey: getGetPayerQueryKey(id), exact: true })
    void client.invalidateQueries({ queryKey: getListPayerRulesQueryKey(id) })
    void client.invalidateQueries({ queryKey: getListPayersQueryKey() })
  }

  return { payer, rules, newer, changed }
}

export function PayerPart({ id, children }: { id: string; children: (known: KnownPayer, tools: Pick<ReturnType<typeof usePayer>, 'newer' | 'changed'>) => ReactNode }) {
  const { payer, rules, newer, changed } = usePayer(id)
  if (payer.isPending || rules.isPending) return <StateView kind="loading" shape="form" label="Loading the payer" />
  if (payer.data && rules.data) return children({ payer: payer.data, rules: rules.data.items }, { newer, changed })
  const failed = payer.data ? rules : payer
  const failure = failed.error ?? new Error('Try again in a moment.')
  return isMissing(failure) ? (
    <EntryNotFound what="payer" list="the list of payers" />
  ) : (
    <StateView kind="error" title="This payer could not be loaded" failure={failure} onRetry={failed.refetch} />
  )
}
