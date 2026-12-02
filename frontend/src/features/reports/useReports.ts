import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type ProjectsReport = components['schemas']['ProjectsReport']
export type ProjectReportRow = components['schemas']['ProjectReportRow']
export type ProjectReport = components['schemas']['ProjectReport']
export type MonthRow = components['schemas']['MonthRow']
export type ExchangeRate = components['schemas']['ExchangeRate']
export type CostEntry = components['schemas']['CostEntry']
export type CostEntryInput = components['schemas']['CostEntryInput']
export type Estimates = components['schemas']['Estimates']
export type EstimatesSave = components['schemas']['EstimatesSave']

const keys = {
  all: (orgId: string) => ['reports', orgId] as const,
  projects: (orgId: string, activeOnly: boolean) => ['reports', orgId, 'projects', activeOnly] as const,
  project: (orgId: string, projectId: string) => ['reports', orgId, 'project', projectId] as const,
  months: (orgId: string) => ['reports', orgId, 'months'] as const,
  rate: (orgId: string) => ['reports', orgId, 'rate'] as const,
  entries: (orgId: string, projectId: string) => ['reports', orgId, 'entries', projectId] as const,
  estimates: (orgId: string, projectId: string) => ['reports', orgId, 'estimates', projectId] as const,
}

/** Any change refreshes every report, which keeps the hooks simple. */
function useReportMutation<T, R>(orgId: string, run: (body: T) => Promise<R>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: run,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.all(orgId) }),
  })
}

export function useProjectsReport(orgId: string, activeOnly: boolean) {
  return useQuery({
    queryKey: keys.projects(orgId, activeOnly),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/reports/projects', {
        params: { path: { orgId }, query: { activeOnly } },
      })
      return data!
    },
  })
}

export function useProjectReport(orgId: string, projectId: string) {
  return useQuery({
    queryKey: keys.project(orgId, projectId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/reports/projects/{projectId}', {
        params: { path: { orgId, projectId } },
      })
      return data!
    },
  })
}

export function useMonthsReport(orgId: string, enabled = true) {
  return useQuery({
    queryKey: keys.months(orgId),
    enabled,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/reports/months', { params: { path: { orgId } } })
      return data!
    },
  })
}

export function useExchangeRate(orgId: string) {
  return useQuery({
    queryKey: keys.rate(orgId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/exchange-rate', { params: { path: { orgId } } })
      return data!
    },
  })
}

export function useSaveExchangeRate(orgId: string) {
  return useReportMutation(orgId, async (body: { usdToInr: string; version: number }) => {
    const { data } = await api.PUT('/organizations/{orgId}/exchange-rate', { params: { path: { orgId } }, body })
    return data!
  })
}

export function useCostEntries(orgId: string, projectId: string) {
  return useQuery({
    queryKey: keys.entries(orgId, projectId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/projects/{projectId}/cost-entries', {
        params: { path: { orgId, projectId } },
      })
      return data!
    },
  })
}

export function useSaveCostEntry(orgId: string, projectId: string) {
  return useReportMutation(orgId, async (input: { id?: string; version?: number; body: CostEntryInput }) => {
    if (input.id) {
      const { data } = await api.PUT('/organizations/{orgId}/cost-entries/{id}', {
        params: { path: { orgId, id: input.id } },
        body: { ...input.body, version: input.version ?? 0 },
      })
      return data!
    }
    const { data } = await api.POST('/organizations/{orgId}/projects/{projectId}/cost-entries', {
      params: { path: { orgId, projectId } },
      body: input.body,
    })
    return data!
  })
}

export function useDeleteCostEntry(orgId: string) {
  return useReportMutation(orgId, async (id: string) => {
    await api.DELETE('/organizations/{orgId}/cost-entries/{id}', { params: { path: { orgId, id } } })
    return null
  })
}

export function useEstimates(orgId: string, projectId: string) {
  return useQuery({
    queryKey: keys.estimates(orgId, projectId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/projects/{projectId}/estimates', {
        params: { path: { orgId, projectId } },
      })
      return data!
    },
  })
}

export function useSaveEstimates(orgId: string, projectId: string) {
  return useReportMutation(orgId, async (body: EstimatesSave) => {
    const { data } = await api.PUT('/organizations/{orgId}/projects/{projectId}/estimates', {
      params: { path: { orgId, projectId } },
      body,
    })
    return data!
  })
}
