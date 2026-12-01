import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type Release = components['schemas']['Release']
export type ReleaseItem = components['schemas']['ReleaseItem']

export function useReleases(orgId: string, projectId: string) {
  return useQuery({
    queryKey: ['releases', orgId, projectId],
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/projects/{projectId}/releases', {
        params: { path: { orgId, projectId } },
      })
      return data!
    },
  })
}

export function useRelease(orgId: string, releaseId: string) {
  return useQuery({
    queryKey: ['release', orgId, releaseId],
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/releases/{releaseId}', {
        params: { path: { orgId, releaseId } },
      })
      return data!
    },
  })
}

export function useAvailableItems(orgId: string, projectId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['release-available', orgId, projectId],
    enabled,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/projects/{projectId}/releases/available-items', {
        params: { path: { orgId, projectId } },
      })
      return data!
    },
  })
}

export function useCreateRelease(orgId: string, projectId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (name: string) => {
      const { data } = await api.POST('/organizations/{orgId}/projects/{projectId}/releases', {
        params: { path: { orgId, projectId } },
        body: { name },
      })
      return data!
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['releases', orgId, projectId] }),
  })
}

export function useReleaseActions(orgId: string, releaseId: string) {
  const queryClient = useQueryClient()
  const path = { orgId, releaseId }
  const lists = () =>
    Promise.all(
      ['releases', 'release-available', 'tasks'].map((key) => queryClient.invalidateQueries({ queryKey: [key] })),
    )
  /** The answer is the release as saved, so the next write carries its new version. */
  const saved = (release: Release) => {
    queryClient.setQueryData(['release', orgId, releaseId], release)
    return lists()
  }
  // A refused write usually means the release changed, so it is loaded again.
  const onError = () => queryClient.invalidateQueries({ queryKey: ['release', orgId, releaseId] })

  return {
    saveNotes: useMutation({
      mutationFn: async ({ notes, version }: { notes: string | null; version: number }) => {
        const { data } = await api.PATCH('/organizations/{orgId}/releases/{releaseId}', {
          params: { path },
          body: { notes, version },
        })
        return data!
      },
      onSuccess: saved,
      onError,
    }),
    saveItems: useMutation({
      mutationFn: async ({ taskIds, version }: { taskIds: string[]; version: number }) => {
        const { data } = await api.PUT('/organizations/{orgId}/releases/{releaseId}/items', {
          params: { path },
          body: { taskIds, version },
        })
        return data!
      },
      onSuccess: saved,
      onError,
    }),
    draftNotes: useMutation({
      mutationFn: async () => {
        const { data } = await api.POST('/organizations/{orgId}/releases/{releaseId}/notes/draft', {
          params: { path },
        })
        return data!.notes
      },
    }),
    improveNotes: useMutation({
      mutationFn: async (draft: string) => {
        const { data } = await api.POST('/organizations/{orgId}/releases/{releaseId}/notes/improve', {
          params: { path },
          body: { draft },
        })
        return data!.notes
      },
    }),
    signOff: useMutation({
      mutationFn: async ({ confirmOpenDefects, version }: { confirmOpenDefects: boolean; version: number }) => {
        const { data } = await api.POST('/organizations/{orgId}/releases/{releaseId}/sign-off', {
          params: { path },
          body: { confirmOpenDefects, version },
        })
        return data!
      },
      onSuccess: saved,
      onError,
    }),
    retry: useMutation({
      mutationFn: async () => {
        const { data } = await api.POST('/organizations/{orgId}/releases/{releaseId}/github/retry', {
          params: { path },
        })
        return data!
      },
      onSuccess: saved,
      onError,
    }),
    remove: useMutation({
      mutationFn: async () => {
        await api.DELETE('/organizations/{orgId}/releases/{releaseId}', { params: { path } })
      },
      onSuccess: lists,
      onError,
    }),
  }
}
