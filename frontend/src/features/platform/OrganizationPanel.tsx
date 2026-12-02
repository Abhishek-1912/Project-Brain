import { useState, type FormEvent } from 'react'
import { Dialog } from '../../components/Dialog'
import { errorText } from '../crm/useCrm'
import {
  LIMITS,
  STATUSES,
  STATUS_LABELS,
  useUpdateSubscription,
  type LimitKey,
  type PlatformOrganization,
  type PlatformPlan,
  type Status,
  type SubscriptionChange,
} from './usePlatform'

const fieldClass = 'w-full rounded-md border border-border bg-surface-low px-3 py-2 text-sm text-text-primary'
const indiaDate = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' })

type Override = { value: string; unlimited: boolean }

/** Present with null means unlimited, a number replaces the plan, and absent uses the plan. */
function readOverrides(saved: Record<string, unknown>) {
  const result = {} as Record<LimitKey, Override>
  for (const { key } of LIMITS) {
    const present = Object.prototype.hasOwnProperty.call(saved, key)
    const value = saved[key]
    result[key] = { value: present && value !== null ? String(value) : '', unlimited: present && value === null }
  }
  return result
}

function writeOverrides(overrides: Record<LimitKey, Override>) {
  const result: Record<string, number | null> = {}
  for (const { key } of LIMITS) {
    const { value, unlimited } = overrides[key]
    if (unlimited) result[key] = null
    else if (value.trim() !== '') result[key] = Number(value)
  }
  return result
}

interface OrganizationPanelProps {
  org: PlatformOrganization
  plans: PlatformPlan[]
  onClose(): void
}

export function OrganizationPanel({ org, plans, onClose }: OrganizationPanelProps) {
  const update = useUpdateSubscription(org.organizationId)
  const [planKey, setPlanKey] = useState(org.planKey)
  const [status, setStatus] = useState(org.status)
  const [trialDate, setTrialDate] = useState(org.trialEndsAt ? indiaDate.format(new Date(org.trialEndsAt)) : '')
  const [overrides, setOverrides] = useState(() => readOverrides(org.limitOverrides))
  const [note, setNote] = useState('')
  const [problem, setProblem] = useState<string | null>(null)
  const planKeys = [...new Set([org.planKey, ...plans.map((plan) => plan.key)])]

  const setOverride = (key: LimitKey, change: Partial<Override>) =>
    setOverrides((current) => ({ ...current, [key]: { ...current[key], ...change } }))

  function submit(event: FormEvent) {
    event.preventDefault()
    const bad = LIMITS.find(({ key }) => {
      const { value, unlimited } = overrides[key]
      return !unlimited && value.trim() !== '' && !(Number(value) >= 0)
    })
    if (bad) {
      setProblem(`${bad.label}: enter a number of 0 or more, or leave it empty to use the plan.`)
      return
    }
    setProblem(null)
    update.mutate(
      {
        planKey,
        status: status as Status,
        // The trial ends at the end of the chosen day in India.
        trialEndsAt: trialDate ? `${trialDate}T23:59:59+05:30` : null,
        // The contract types overrides as an object with no listed keys, which generates Record<string, never>.
        overrides: writeOverrides(overrides) as unknown as SubscriptionChange['overrides'],
        note: note.trim() || null,
        version: org.version,
      },
      { onSuccess: onClose },
    )
  }

  const failure = problem ?? errorText(update.error, 'The change wasn’t saved. Try again.')

  return (
    <Dialog title={org.name} onClose={onClose} placement="side">
      <form className="mt-5 flex flex-col gap-4" noValidate onSubmit={submit}>
        <label className="flex flex-col gap-1.5 text-sm font-medium text-text-primary">
          Plan
          <select className={fieldClass} value={planKey} onChange={(event) => setPlanKey(event.target.value)}>
            {planKeys.map((key) => (
              <option key={key} value={key}>
                {plans.find((plan) => plan.key === key)?.name ?? key}
              </option>
            ))}
          </select>
        </label>
        <label className="flex flex-col gap-1.5 text-sm font-medium text-text-primary">
          Status
          <select className={fieldClass} value={status} onChange={(event) => setStatus(event.target.value)}>
            {STATUSES.map((value) => (
              <option key={value} value={value}>
                {STATUS_LABELS[value]}
              </option>
            ))}
          </select>
        </label>
        <label className="flex flex-col gap-1.5 text-sm font-medium text-text-primary">
          Trial ends
          <input type="date" className={fieldClass} value={trialDate} onChange={(event) => setTrialDate(event.target.value)} />
        </label>

        <fieldset className="flex flex-col gap-2">
          <legend className="text-sm font-medium text-text-primary">Limit overrides</legend>
          <p className="text-xs text-text-meta">Leave a field empty to use the plan’s limit.</p>
          {LIMITS.map(({ key, label }) => (
            <div key={key} className="grid grid-cols-[1fr_7rem_auto] items-center gap-2 text-sm">
              <span>{label}</span>
              <input
                type="number"
                min={0}
                step={key === 'aiMonthlyUsd' ? '0.01' : '1'}
                aria-label={`${label} override`}
                className={`${fieldClass} py-1`}
                disabled={overrides[key].unlimited}
                value={overrides[key].value}
                onChange={(event) => setOverride(key, { value: event.target.value })}
              />
              <label className="flex items-center gap-1 text-xs">
                <input
                  type="checkbox"
                  aria-label={`${label} unlimited`}
                  checked={overrides[key].unlimited}
                  onChange={(event) => setOverride(key, { unlimited: event.target.checked })}
                />
                Unlimited
              </label>
            </div>
          ))}
        </fieldset>

        <div className="flex flex-col gap-1.5">
          <label htmlFor="subscription-note" className="text-sm font-medium text-text-primary">
            Note
          </label>
          <textarea
            id="subscription-note"
            aria-describedby="subscription-note-hint"
            className={`${fieldClass} min-h-20`}
            maxLength={500}
            value={note}
            onChange={(event) => setNote(event.target.value)}
          />
          <p id="subscription-note-hint" className="text-xs text-text-meta">
            The customer never sees this. Saving replaces the earlier note.
          </p>
        </div>

        {failure && (
          <p role="alert" className="text-sm text-error-text">
            {failure}
          </p>
        )}

        <div className="flex justify-end gap-3">
          <button type="button" className="rounded-md px-3 py-2 text-sm text-text-secondary hover:text-text-primary" onClick={onClose}>
            Cancel
          </button>
          <button
            type="submit"
            disabled={update.isPending}
            className="rounded-md bg-primary px-4 py-2 text-sm font-medium text-on-primary hover:bg-primary-hover disabled:opacity-60"
          >
            Save
          </button>
        </div>
      </form>
    </Dialog>
  )
}
