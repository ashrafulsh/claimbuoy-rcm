import { InputNumber } from 'antd'

const CENTS = 100
const MOST = 99_999_999.99

interface MoneyInputProps {
  id?: string
  value?: number
  onChange?: (cents: number | undefined) => void
}

export function MoneyInput({ id, value, onChange }: MoneyInputProps) {
  return (
    <InputNumber<number>
      id={id}
      min={0}
      max={MOST}
      precision={2}
      prefix="$"
      value={value === undefined ? null : value / CENTS}
      onChange={(dollars) => onChange?.(dollars === null ? undefined : Math.round(dollars * CENTS))}
    />
  )
}
