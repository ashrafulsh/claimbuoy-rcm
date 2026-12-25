import { Input } from 'antd'
import type { ComponentProps } from 'react'

interface DayInputProps extends Omit<ComponentProps<typeof Input>, 'value' | 'onChange'> {
  value?: string
  onChange?: (day: string | undefined) => void
}

export function DayInput({ value, onChange, ...rest }: DayInputProps) {
  return <Input {...rest} className="cb-day" type="date" min="1990-01-01" max="2199-12-31" value={value ?? ''} onChange={({ target }) => onChange?.(target.value || undefined)} />
}
