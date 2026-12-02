import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, ApiError } from '../../api/client'
import type { components } from '../../api/schema'

export type PlatformOrganization = components['schemas']['PlatformOrganization']
export type SubscriptionChange = components['schemas']['PlatformSubscriptionChange']
export type PlatformPlan = components['schemas']['PlatformPlan']
export type PlanChange = components['schemas']['PlatformPlanChange']
export type PlatformSettings = components['schemas']['PlatformSettings']
export type SettingsChange = components['schemas']['PlatformSettingsChange']
export type PlatformAuditEvent = components['schemas']['PlatformAuditEvent']

/** The limit keys, in the order the console shows them. They are also the override keys. */
export const LIMITS = [
  { key: 'members', label: 'Members' },
  { key: 'projects', label: 'Projects' },
  { key: 'aiMonthlyUsd', label: 'AI dollars per month' },
  { key: 'aiMonthlyTokens', label: 'AI tokens per month' },
  { key: 'agentRunsPerMonth', label: 'Agent runs per month' },
  { key: 'storageMb', label: 'Storage (MB)' },
  { key: 'integrations', label: 'Integrations' },
  { key: 'concurrentCodingRuns', label: 'Coding runs at once' },
] as const

export type LimitKey = (typeof LIMITS)[number]['key']

export const STATUSES = ['TRIAL', 'ACTIVE', 'SUSPENDED', 'CANCELLED'] as const
export type Status = (typeof STATUSES)[number]

export const STATUS_LABELS: Record<Status, string> = {
  TRIAL: 'Trial',
  ACTIVE: 'Active',
  SUSPENDED: 'Suspended',
  CANCELLED: 'Cancelled',
}

const keys = {
  all: ['platform'] as const,
  me: ['platform', 'me'] as const,
  organizations: (status: string, plan: string) => ['platform', 'organizations', status, plan] as const,
  plans: ['platform', 'plans'] as const,
  settings: ['platform', 'settings'] as const,
  audit: ['platform', 'audit'] as const,
}

/** A 404 means "not an operator", which is an answer, not an error. */
export function usePlatformMe() {
  return useQuery({
    queryKey: keys.me,
    queryFn: async () => {
      try {
        const { data } = await api.GET('/platform/me')
        return data!.operator
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return false
        throw error
      }
    },
  })
}

export function usePlatformOrganizations(status: string, plan: string) {
  return useQuery({
    queryKey: keys.organizations(status, plan),
    queryFn: async () => {
      const { data } = await api.GET('/platform/organizations', {
        params: { query: { status: status || undefined, plan: plan || undefined } },
      })
      return data!
    },
  })
}

export function usePlatformPlans() {
  return useQuery({
    queryKey: keys.plans,
    queryFn: async () => {
      const { data } = await api.GET('/platform/plans')
      return data!
    },
  })
}

export function usePlatformSettings() {
  return useQuery({
    queryKey: keys.settings,
    queryFn: async () => {
      const { data } = await api.GET('/platform/settings')
      return data!
    },
  })
}

export function usePlatformAudit() {
  return useQuery({
    queryKey: keys.audit,
    queryFn: async () => {
      const { data } = await api.GET('/platform/audit', { params: { query: { limit: 100 } } })
      return data!
    },
  })
}

/** Any change refreshes the whole console, audit included. */
function usePlatformMutation<T>(run: (body: T) => Promise<unknown>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: run,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.all, predicate: (q) => q.queryKey[1] !== 'me' }),
  })
}

export function useUpdateSubscription(orgId: string) {
  return usePlatformMutation((body: SubscriptionChange) =>
    api.PUT('/platform/organizations/{orgId}/subscription', { params: { path: { orgId } }, body }),
  )
}

export function useUpdatePlan(key: string) {
  return usePlatformMutation((body: PlanChange) => api.PUT('/platform/plans/{key}', { params: { path: { key } }, body }))
}

export function useUpdateSettings() {
  return usePlatformMutation((body: SettingsChange) => api.PUT('/platform/settings', { body }))
}
