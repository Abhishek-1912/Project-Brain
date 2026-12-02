import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'
import { isActiveRun } from './useRequirements'

export type RequirementItem = components['schemas']['RequirementItem']
export type RequirementItemUpdate = components['schemas']['RequirementItemUpdate']
export type RequirementRepair = NonNullable<components['schemas']['RequirementInventory']['repairs']>[number]

export type UnclaimedReason = NonNullable<components['schemas']['RequirementInventory']['unclaimed'][number]['reason']>

const inventoryKey = (orgId: string, documentId: string) => ['requirement-inventory', orgId, documentId] as const

export function useInventory(orgId: string, documentId: string) {
  return useQuery({
    queryKey: inventoryKey(orgId, documentId),
    refetchInterval: (query) => (isActiveRun(query.state.data?.latestRun) ? 1500 : false),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/requirements/{documentId}/inventory', {
        params: { path: { orgId, documentId } },
      })
      return data!
    },
  })
}

export function useExtractRequirements(orgId: string, documentId: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async (fresh: boolean) => {
      const { data } = await api.POST('/organizations/{orgId}/requirements/{documentId}/inventory/extract', {
        params: { path: { orgId, documentId }, query: { fresh } },
      })
      return { reused: Boolean(data!.reused) }
    },
    onSettled: () => client.invalidateQueries({ queryKey: inventoryKey(orgId, documentId) }),
  })
}

export function useUpdateRequirement(orgId: string, documentId: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async ({ itemId, body }: { itemId: string; body: RequirementItemUpdate }) => {
      await api.PATCH('/organizations/{orgId}/requirement-items/{itemId}', {
        params: { path: { orgId, itemId } },
        body,
      })
    },
    onSettled: () => client.invalidateQueries({ queryKey: inventoryKey(orgId, documentId) }),
  })
}

export function useRepairRequirement(orgId: string, documentId: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async ({ itemId, kind, version }: { itemId: string; kind: RequirementRepair['kind']; version: number }) => {
      await api.POST('/organizations/{orgId}/requirement-items/{itemId}/repair', {
        params: { path: { orgId, itemId } },
        body: { kind, version },
      })
    },
    onSettled: () => client.invalidateQueries({ queryKey: inventoryKey(orgId, documentId) }),
  })
}
