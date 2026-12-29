import { Button, Input, Modal } from 'antd'
import { useId, useState } from 'react'
import { asFailure, needsNewSignIn, type Failure } from './failure'
import { Trace } from './StateView'

interface ConfirmActionProps {
  action: string
  object: string
  effect: string
  askReason?: boolean
  longest?: number
  danger?: boolean
  onConfirm: (reason: string) => Promise<unknown>
}

export function ConfirmAction({ action, object, effect, askReason = false, longest = 500, danger = true, onConfirm }: ConfirmActionProps) {
  const [open, setOpen] = useState(false)
  const [reason, setReason] = useState('')
  const [running, setRunning] = useState(false)
  const [failure, setFailure] = useState<Failure>()
  const reasonId = useId()

  function close() {
    if (running) return
    setOpen(false)
    setReason('')
    setFailure(undefined)
  }

  async function confirm() {
    if (running) return
    setRunning(true)
    setFailure(undefined)
    try {
      await onConfirm(reason.trim())
      setOpen(false)
      setReason('')
    } catch (thrown) {
      setFailure(asFailure(thrown))
    } finally {
      setRunning(false)
    }
  }

  return (
    <>
      <Button
        danger={danger}
        onClick={() => {
          setOpen(true)
        }}
      >
        {action}
      </Button>
      <Modal
        title={`${action}: ${object}`}
        open={open}
        onCancel={close}
        onOk={() => void confirm()}
        okText={action}
        okButtonProps={{ danger, loading: running, disabled: askReason && !reason.trim() }}
        cancelText="Go back"
        cancelButtonProps={{ disabled: running }}
        mask={{ closable: false }}
      >
        <p>{effect}</p>
        {askReason ? (
          <div className="cb-field">
            <label htmlFor={reasonId}>Reason, kept with the change</label>
            <Input.TextArea
              id={reasonId}
              rows={2}
              maxLength={longest}
              value={reason}
              onChange={(event) => {
                setReason(event.target.value)
              }}
            />
          </div>
        ) : null}
        {failure ? (
          <div role="alert">
            <p className="cb-danger">{failure.faults?.[0]?.detail ?? failure.message}</p>
            {needsNewSignIn(failure) ? <a href={`/auth/login?return=${encodeURIComponent(location.pathname + location.search)}`}>Sign in again and come back here</a> : <Trace id={failure.traceId} />}
          </div>
        ) : null}
      </Modal>
    </>
  )
}
