import type { AppealLevel } from '../../target/generated/billing'
import { Button, InputNumber, Select } from '../ui'
import { choices } from './words'
import { LETTER_BASES } from './rules'

const MOST = 5

interface AppealLevelsProps {
  id?: string
  value?: AppealLevel[]
  onChange?: (levels: AppealLevel[]) => void
}

export function AppealLevels({ id, value = [], onChange }: AppealLevelsProps) {
  const change = (at: number, part: Partial<AppealLevel>) => onChange?.(value.map((level, index) => (index === at ? { ...level, ...part } : level)))
  return (
    <div id={id} className="cb-choices">
      {value.map(({ days, basis }, at) => (
        <div key={at} role="group" aria-label={`Appeal ${String(at + 1)}`} className="cb-level">
          <InputNumber
            aria-label="Days"
            min={1}
            max={3650}
            precision={0}
            suffix="days after"
            value={days}
            onChange={(next) => {
              change(at, { days: next as number })
            }}
          />
          <Select
            aria-label="Counted from"
            value={basis}
            options={choices(LETTER_BASES)}
            onChange={(next) => {
              change(at, { basis: next })
            }}
          />
          {at === value.length - 1 ? (
            <Button aria-label={`Remove appeal ${String(at + 1)}`} onClick={() => onChange?.(value.slice(0, -1))}>
              Remove
            </Button>
          ) : null}
        </div>
      ))}
      {value.length < MOST ? (
        <div>
          <Button onClick={() => onChange?.([...value, { days: 180, basis: 'SENT' }])}>Add appeal level</Button>
        </div>
      ) : null}
    </div>
  )
}
