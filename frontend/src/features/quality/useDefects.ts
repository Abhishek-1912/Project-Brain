import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type Severity = components['schemas']['DefectSeverity']
export type DefectReport = components['schemas']['DefectReport']

export const SEVERITY_LABELS: Record<Severity, string> = {
  CRITICAL: 'Critical',
  HIGH: 'High',
  MEDIUM: 'Medium',
  LOW: 'Low',
}

export const SEVERITIES = Object.keys(SEVERITY_LABELS) as Severity[]

export const DEFECT_PAGE_SIZE = 20

export interface DefectFilter {
  open?: boolean
  severity?: Severity
  page: number
}

// Keys start like the task list's, so any task write refreshes these too.
export function useDefects(orgId: string, projectId: string, filter: DefectFilter) {
  return useQuery({
    queryKey: ['tasks', orgId, projectId, 'defects', filter],
    placeholderData: keepPreviousData,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/projects/{projectId}/tasks', {
        params: {
          path: { orgId, projectId },
          query: {
            type: 'DEFECT',
            open: filter.open,
            severity: filter.severity,
            page: filter.page,
            size: DEFECT_PAGE_SIZE,
          },
        },
      })
      return data!
    },
  })
}

export function useTaskDefects(orgId: string, projectId: string, taskId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['tasks', orgId, projectId, 'defects-of', taskId],
    enabled,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/tasks/{taskId}/defects', {
        params: { path: { orgId, taskId } },
      })
      return data!
    },
  })
}

/** The task a defect was found in. Null when it has none or it was deleted. */
export function useSourceTask(orgId: string, projectId: string, taskId: string | null | undefined) {
  return useQuery({
    queryKey: ['tasks', orgId, projectId, 'one', taskId],
    enabled: Boolean(taskId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/tasks/{taskId}', {
        params: { path: { orgId, taskId: taskId! } },
      })
      return data!
    },
  })
}

export function useReportDefect(orgId: string, projectId: string, taskId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: DefectReport) => {
      const { data } = await api.POST('/organizations/{orgId}/tasks/{taskId}/defects', {
        params: { path: { orgId, taskId } },
        body,
      })
      return data!
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['tasks', orgId, projectId] }),
  })
}
