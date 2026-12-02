import { daysLeft, useSubscription } from './usePlans'

const READ_ONLY = 'This organization is read-only. Ask the platform owner.'

/** A line under the header when the trial ends soon or the organization is read-only. */
export function PlanBanner({ orgId }: { orgId: string }) {
  const { data } = useSubscription(orgId)
  if (!data) return null

  let text: string | null = null
  if (data.readOnly) {
    text = READ_ONLY
  } else if (data.effectiveStatus === 'TRIAL' && data.trialEndsAt) {
    const days = daysLeft(data.trialEndsAt)
    if (days <= 7) text = `Trial ends in ${days} ${days === 1 ? 'day' : 'days'}`
  }
  if (!text) return null

  return (
    <p role="status" className="mb-6 rounded-md bg-warning-tint px-3 py-2 text-sm text-text-primary">
      {text}
    </p>
  )
}
