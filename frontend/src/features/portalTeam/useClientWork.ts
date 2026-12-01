import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type ScopeVersion = components['schemas']['ScopeVersion']
export type ReleaseAcceptance = components['schemas']['ReleaseAcceptance']

export const SCOPE_STATUS_LABELS: Record<ScopeVersion['status'], string> = {
  SENT: 'Waiting for the client',
  APPROVED: 'Approved',
  CHANGES_REQUESTED: 'Changes asked for',
  WITHDRAWN: 'Withdrawn',
}

export const ACCEPTANCE_LABELS: Record<ReleaseAcceptance['status'], string> = {
  PENDING: 'Waiting for the client',
  ACCEPTED: 'Accepted',
  PROBLEM_REPORTED: 'Problem reported',
}

const keys = {
  client: (orgId: string, projectId: string) => ['client-work', orgId, 'client', projectId] as const,
  scopes: (orgId: string, projectId: string) => ['client-work', orgId, 'scopes', projectId] as const,
  stories: (orgId: string, projectId: string) => ['client-work', orgId, 'stories', projectId] as const,
  acceptance: (orgId: string, releaseId: string) => ['client-work', orgId, 'acceptance', releaseId] as const,
  decisions: (orgId: string) => ['client-work', orgId, 'decisions'] as const,
}

/** The project's client, or null when it has none. */
export function useProjectClient(orgId: string, projectId: string) {
  return useQuery({
    queryKey: keys.client(orgId, projectId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/projects/{projectId}/client', {
        params: { path: { orgId, projectId } },
      })
      return data ?? null
    },
  })
}

export function useScopeVersions(orgId: string, projectId: string) {
  return useQuery({
    queryKey: keys.scopes(orgId, projectId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/projects/{projectId}/scope-versions', {
        params: { path: { orgId, projectId } },
      })
      return data!
    },
  })
}

export function useScopeStories(orgId: string, projectId: string) {
  return useQuery({
    queryKey: keys.stories(orgId, projectId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/projects/{projectId}/scope-versions/stories', {
        params: { path: { orgId, projectId } },
      })
      return data!
    },
  })
}

export function useSendScope(orgId: string, projectId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: { summary: string; storyIds: string[] }) => {
      const { data } = await api.POST('/organizations/{orgId}/projects/{projectId}/scope-versions', {
        params: { path: { orgId, projectId } },
        body,
      })
      return data!
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.scopes(orgId, projectId) }),
  })
}

export function useWithdrawScope(orgId: string, projectId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (versionId: string) => {
      await api.POST('/organizations/{orgId}/scope-versions/{versionId}/withdraw', {
        params: { path: { orgId, versionId } },
      })
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.scopes(orgId, projectId) }),
  })
}

/** The client's acceptance of a release, or null when it was not sent. */
export function useReleaseAcceptance(orgId: string, releaseId: string) {
  return useQuery({
    queryKey: keys.acceptance(orgId, releaseId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/releases/{releaseId}/client-acceptance', {
        params: { path: { orgId, releaseId } },
      })
      return data ?? null
    },
  })
}

export function useSendRelease(orgId: string, releaseId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      const { data } = await api.POST('/organizations/{orgId}/releases/{releaseId}/client-acceptance', {
        params: { path: { orgId, releaseId } },
      })
      return data!
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.acceptance(orgId, releaseId) }),
  })
}

export function useClientDecisions(orgId: string, enabled: boolean) {
  return useQuery({
    queryKey: keys.decisions(orgId),
    enabled,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/client-decisions', { params: { path: { orgId } } })
      return data!
    },
  })
}
