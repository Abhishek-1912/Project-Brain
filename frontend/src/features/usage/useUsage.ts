import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type UsageReport = components['schemas']['UsageReport']
export type Budget = components['schemas']['Budget']

const usageKey = (orgId: string) => ['usage', orgId] as const

/** Only Owners and Admins may read spending. */
export function useUsage(orgId: string, enabled = true) {
  return useQuery({
    queryKey: usageKey(orgId),
    enabled,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/usage', { params: { path: { orgId } } })
      return data!
    },
  })
}

export function useSaveBudget(orgId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: Budget) => {
      await api.PUT('/organizations/{orgId}/budget', { params: { path: { orgId } }, body })
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: usageKey(orgId) }),
  })
}
