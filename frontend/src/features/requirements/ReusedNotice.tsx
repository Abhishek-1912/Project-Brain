import { useState } from 'react'
import { Dialog } from '../../components/Dialog'
import { primaryButton, quietButton } from './TestModeBanner'

export function ReusedNotice({
  message,
  action,
  explanation,
  canRun,
  onConfirm,
}: {
  message: string
  action: string
  explanation: string
  canRun: boolean
  onConfirm(): void
}) {
  const [confirming, setConfirming] = useState(false)
  return (
    <div className="mt-2 flex flex-wrap items-center gap-3">
      <p role="status" className="text-sm text-info">
        {message}
      </p>
      {canRun && (
        <button type="button" className={quietButton} onClick={() => setConfirming(true)}>
          {action}
        </button>
      )}
      {confirming && (
        <Dialog title={`${action}?`} onClose={() => setConfirming(false)}>
          <p className="mt-2 text-sm leading-6">{explanation}</p>
          <div className="mt-4 flex justify-end gap-2">
            <button type="button" className={quietButton} onClick={() => setConfirming(false)}>
              Cancel
            </button>
            <button
              type="button"
              className={primaryButton}
              onClick={() => {
                setConfirming(false)
                onConfirm()
              }}
            >
              Run again
            </button>
          </div>
        </Dialog>
      )}
    </div>
  )
}
