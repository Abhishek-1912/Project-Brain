import { useState, type FormEvent } from 'react'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { errorText } from '../crm/useCrm'
import { LIMITS, usePlatformPlans, useUpdatePlan, type LimitKey, type PlatformPlan } from './usePlatform'

const fieldClass = 'w-full rounded-md border border-border bg-surface-low px-2 py-1 text-sm text-text-primary'

/** Money fields stay as text so "5.00" is sent as written. */
const MONEY = new Set(['aiMonthlyUsd', 'priceMonthly', 'priceYearly'])
const PRICES = [
  { key: 'priceMonthly', label: 'Price per month (₹)' },
  { key: 'priceYearly', label: 'Price per year (₹)' },
] as const
type Field = LimitKey | (typeof PRICES)[number]['key']

const show = (value: unknown) => (value === null || value === undefined ? '' : String(value))

function PlanForm({ plan }: { plan: PlatformPlan }) {
  const update = useUpdatePlan(plan.key)
  const [name, setName] = useState(plan.name)
  const [active, setActive] = useState(plan.active)
  const [values, setValues] = useState(() => {
    const result = {} as Record<Field, string>
    for (const { key } of [...PRICES, ...LIMITS]) result[key] = show(plan[key])
    return result
  })

  function submit(event: FormEvent) {
    event.preventDefault()
    const numbers: Record<string, string | number | null> = {}
    // An empty field means unlimited (for a price: no price shown).
    for (const [key, value] of Object.entries(values)) {
      const text = value.trim()
      numbers[key] = text === '' ? null : MONEY.has(key) ? text : Number(text)
    }
    update.mutate({ ...numbers, name: name.trim(), active, version: plan.version })
  }

  const field = (key: Field, label: string) => (
    <label key={key} className="flex flex-col gap-1 text-xs">
      {label}
      <input
        type="number"
        min={0}
        step={MONEY.has(key) ? '0.01' : '1'}
        className={fieldClass}
        value={values[key]}
        onChange={(event) => setValues((current) => ({ ...current, [key]: event.target.value }))}
      />
    </label>
  )

  return (
    <form aria-label={`${plan.name} plan`} noValidate onSubmit={submit} className="rounded-lg border border-border bg-surface p-4">
      <div className="flex flex-wrap items-end gap-4">
        <label className="flex flex-col gap-1 text-xs">
          Name
          <input className={fieldClass} maxLength={60} value={name} onChange={(event) => setName(event.target.value)} />
        </label>
        <span className="font-mono text-xs text-text-meta">{plan.key}</span>
        <label className="flex items-center gap-2 text-sm">
          <input type="checkbox" checked={active} onChange={(event) => setActive(event.target.checked)} />
          Active
        </label>
      </div>
      <div className="mt-3 grid grid-cols-2 gap-3 sm:grid-cols-4">
        {PRICES.map(({ key, label }) => field(key, label))}
        {LIMITS.map(({ key, label }) => field(key, label))}
      </div>
      <p className="mt-2 text-xs text-text-meta">Leave a limit empty for unlimited.</p>
      {update.error && (
        <p role="alert" className="mt-2 text-sm text-error-text">
          {errorText(update.error, 'The plan wasn’t saved. Try again.')}
        </p>
      )}
      {update.isSuccess && (
        <p role="status" className="mt-2 text-sm">
          Saved.
        </p>
      )}
      <button
        type="submit"
        aria-label={`Save ${plan.name}`}
        disabled={update.isPending}
        className="mt-3 rounded-md bg-primary px-4 py-2 text-sm font-medium text-on-primary hover:bg-primary-hover disabled:opacity-60"
      >
        Save
      </button>
    </form>
  )
}

export function PlansTab() {
  const plans = usePlatformPlans()
  if (plans.isPending) return <LoadingState label="Loading plans" />
  if (!plans.data) return <InlineAlert title="Plans didn’t load" description="Check your connection, then try again." />
  return (
    <section className="flex flex-col gap-4">
      <p className="max-w-prose text-sm leading-6">
        Changes apply at once to every organization on the plan. Nothing already made is removed.
      </p>
      {plans.data.map((plan) => (
        // A new version after a save resets the form to what the server holds.
        <PlanForm key={`${plan.key}-${plan.version}`} plan={plan} />
      ))}
    </section>
  )
}
