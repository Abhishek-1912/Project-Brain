import { useQuery } from '@tanstack/react-query'
import { api, ApiError } from '../../api/client'
import type { components } from '../../api/schema'

export type Subscription = components['schemas']['SubscriptionView']
export type LimitView = components['schemas']['LimitView']

const DAY = 24 * 60 * 60 * 1000

export const subscriptionKey = (orgId: string) => ['subscription', orgId] as const

export function useSubscription(orgId: string, enabled = true) {
  return useQuery({
    queryKey: subscriptionKey(orgId),
    enabled,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/subscription', { params: { path: { orgId } } })
      return data!
    },
  })
}

/** Whole days until the trial ends, rounded up, so the last few hours still read "1 day". */
export function daysLeft(trialEndsAt: string, now = Date.now()) {
  return Math.ceil((new Date(trialEndsAt).getTime() - now) / DAY)
}

/** The server's error code, such as PLAN_LIMIT_REACHED, when there is one. */
export function problemCode(error: unknown) {
  return error instanceof ApiError ? (error.problem as { code?: string }).code : undefined
}
