import { CheckCircleOutlined, ClockCircleOutlined, CloseCircleOutlined, ExclamationCircleOutlined, FieldTimeOutlined, MinusCircleOutlined } from '@ant-design/icons'
import type { ComponentType } from 'react'

export type Tone = 'quiet' | 'waiting' | 'good' | 'attention' | 'late' | 'danger'

export type StateMap = Record<string, { word: string; tone: Tone; icon?: ComponentType }>

const ICONS: Record<Tone, ComponentType> = {
  quiet: MinusCircleOutlined,
  waiting: ClockCircleOutlined,
  good: CheckCircleOutlined,
  attention: ExclamationCircleOutlined,
  late: FieldTimeOutlined,
  danger: CloseCircleOutlined,
}

export function StatusTag({ state, states }: { state: string; states: StateMap }) {
  const { word, tone, icon } = states[state] ?? { word: state, tone: 'quiet' as const, icon: undefined }
  const Icon = icon ?? ICONS[tone]
  return (
    <span className={`cb-status cb-tone-${tone}`} title={word}>
      <Icon aria-hidden />
      <span className="cb-one-line">{word}</span>
    </span>
  )
}
