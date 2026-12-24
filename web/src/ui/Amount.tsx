import { useSettings } from './settings'

const CENTS = 100

export function showMoney(cents: number, locale: string) {
  return new Intl.NumberFormat(locale, { style: 'currency', currency: 'USD', currencyDisplay: 'narrowSymbol' }).format((cents + 0) / CENTS)
}

export function Amount({ cents }: { cents: number }) {
  return <span className="cb-figures cb-amount">{showMoney(cents, useSettings().locale)}</span>
}
