import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useSubscription, type LimitView, type Subscription } from './usePlans'

const STATUS_LABELS: Record<Subscription['effectiveStatus'], string> = {
  TRIAL: 'Trial',
  ACTIVE: 'Active',
  SUSPENDED: 'Suspended',
  CANCELLED: 'Cancelled',
  TRIAL_ENDED: 'Trial ended',
}

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' })
const count = (value: number) => value.toLocaleString('en-US')

function maxText(row: LimitView) {
  const max = row.max as number | string
  return row.limit === 'aiMonthlyUsd' ? `$${Number(max).toFixed(2)}` : count(Number(max))
}

function LimitRow({ row }: { row: LimitView }) {
  const unlimited = row.max === null || row.max === undefined
  const used = row.used
  let text: string
  if (used === null) text = unlimited ? 'Unlimited' : `Up to ${maxText(row)}`
  else text = unlimited ? `${count(used)} used, Unlimited` : `${count(used)} of ${maxText(row)}`
  const max = Number(row.max)

  return (
    <li className="py-3">
      <p className="flex flex-wrap justify-between gap-2 text-sm">
        <span className="font-medium text-text-primary">{row.label}</span>
        <span>{text}</span>
      </p>
      {!unlimited && used !== null && (
        <progress aria-label={`${row.label} used`} className="mt-1 h-2 w-full" max={max || 1} value={Math.min(used, max)} />
      )}
    </li>
  )
}

export function PlanUsagePage() {
  const { org, can } = useCurrentOrg()
  const allowed = can('MANAGE_PROJECTS')
  const subscription = useSubscription(org.id, allowed)

  if (!allowed) {
    return <InlineAlert title="The plan is for Owners and Admins" description="Ask an Owner or Admin about the plan." />
  }
  if (subscription.isPending) return <LoadingState label="Loading the plan" />
  if (!subscription.data) {
    return <InlineAlert title="The plan didn’t load" description="Check your connection, then try again." />
  }
  const plan = subscription.data

  return (
    <section className="max-w-xl">
      <h2 className="text-lg font-semibold text-text-primary">Plan and usage</h2>
      <dl className="mt-4 grid grid-cols-[auto_1fr] gap-x-6 gap-y-1 text-sm">
        <dt className="text-text-meta">Plan</dt>
        <dd className="text-text-primary">{plan.planName}</dd>
        <dt className="text-text-meta">Status</dt>
        <dd className="text-text-primary">{STATUS_LABELS[plan.effectiveStatus]}</dd>
        {plan.trialEndsAt && (
          <>
            <dt className="text-text-meta">Trial ends</dt>
            <dd className="text-text-primary">{dateFormat.format(new Date(plan.trialEndsAt))}</dd>
          </>
        )}
      </dl>
      <p className="mt-4 text-sm leading-6">To change the plan, ask the platform owner.</p>
      <h3 className="mt-6 text-base font-semibold text-text-primary">Limits</h3>
      <ul aria-label="Limits" className="divide-y divide-hairline">
        {plan.limits.map((row) => (
          <LimitRow key={row.limit} row={row} />
        ))}
      </ul>
    </section>
  )
}
