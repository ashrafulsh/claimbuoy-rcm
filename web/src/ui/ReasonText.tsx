import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { StatusTag, type StateMap } from './StatusTag'

const WEIGHTS: StateMap = {
  ERROR: { word: 'stops the claim', tone: 'danger' },
  WARNING: { word: 'look at it', tone: 'attention' },
  ACCEPTED: { word: 'accepted', tone: 'quiet' },
}

interface ReasonTextProps {
  weight: 'ERROR' | 'WARNING' | 'ACCEPTED'
  message: string
  fix: string
  repair?: { label: string; to: string } | undefined
  children?: ReactNode
}

export function ReasonText({ weight, message, fix, repair, children }: ReasonTextProps) {
  return (
    <div className="cb-reason">
      <StatusTag state={weight} states={WEIGHTS} />
      <div>
        <p className="cb-reason-message">{message}</p>
        <p>
          {fix} {repair ? <Link to={repair.to}>{repair.label}</Link> : null}
        </p>
        {children}
      </div>
    </div>
  )
}
