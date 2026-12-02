import { useState, type FormEvent } from 'react'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { errorText } from '../crm/useCrm'
import { usePlatformSettings, useUpdateSettings, type PlatformSettings } from './usePlatform'

const fieldClass = 'w-28 rounded-md border border-border bg-surface-low px-3 py-2 text-sm text-text-primary'

function SettingsForm({ settings }: { settings: PlatformSettings }) {
  const update = useUpdateSettings()
  const [open, setOpen] = useState(settings.organizationsOpen)
  const [trialDays, setTrialDays] = useState(String(settings.trialDays))
  const [maxTrials, setMaxTrials] = useState(String(settings.maxTrialOrgsPerUser))

  function submit(event: FormEvent) {
    event.preventDefault()
    // The server checks the bounds and says what is wrong.
    update.mutate({
      organizationsOpen: open,
      trialDays: Number(trialDays),
      maxTrialOrgsPerUser: Number(maxTrials),
      version: settings.version,
    })
  }

  return (
    <form noValidate onSubmit={submit} className="flex max-w-md flex-col gap-4">
      <label className="flex items-center gap-2 text-sm text-text-primary">
        <input type="checkbox" checked={open} onChange={(event) => setOpen(event.target.checked)} />
        Anyone signed in can create an organization
      </label>
      <label className="flex flex-col gap-1.5 text-sm font-medium text-text-primary">
        Trial length in days
        <input type="number" min={1} max={365} className={fieldClass} value={trialDays} onChange={(event) => setTrialDays(event.target.value)} />
      </label>
      <label className="flex flex-col gap-1.5 text-sm font-medium text-text-primary">
        Trial organizations per person
        <input type="number" min={1} className={fieldClass} value={maxTrials} onChange={(event) => setMaxTrials(event.target.value)} />
      </label>
      {update.error && (
        <p role="alert" className="text-sm text-error-text">
          {errorText(update.error, 'The settings weren’t saved. Try again.')}
        </p>
      )}
      {update.isSuccess && <p role="status" className="text-sm">Saved.</p>}
      <button
        type="submit"
        disabled={update.isPending}
        className="self-start rounded-md bg-primary px-4 py-2 text-sm font-medium text-on-primary hover:bg-primary-hover disabled:opacity-60"
      >
        Save settings
      </button>
    </form>
  )
}

export function SettingsTab() {
  const settings = usePlatformSettings()
  if (settings.isPending) return <LoadingState label="Loading settings" />
  if (!settings.data) return <InlineAlert title="Settings didn’t load" description="Check your connection, then try again." />
  return <SettingsForm key={settings.data.version} settings={settings.data} />
}
