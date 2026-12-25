import { Button } from 'antd'
import { useState } from 'react'
import { asFailure, type Failure } from './failure'
import { Trace } from './StateView'

interface ActionButtonProps {
  action: string
  running: string
  disabled?: boolean
  onAct: () => Promise<unknown>
}

export function ActionButton({ action, running, disabled = false, onAct }: ActionButtonProps) {
  const [acting, setActing] = useState(false)
  const [failure, setFailure] = useState<Failure>()

  async function act() {
    if (acting) return
    setActing(true)
    setFailure(undefined)
    try {
      await onAct()
    } catch (thrown) {
      setFailure(asFailure(thrown))
    } finally {
      setActing(false)
    }
  }

  return (
    <div className="cb-action">
      <div className="cb-form-end">
        <Button type="primary" disabled={disabled} loading={acting} onClick={() => void act()}>
          {action}
        </Button>
        <span role="status">{acting ? running : ''}</span>
      </div>
      {failure ? (
        <div role="alert" className="cb-form-failure">
          <p className="cb-danger">{failure.message}</p>
          <Trace id={failure.traceId} />
        </div>
      ) : null}
    </div>
  )
}
