import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type ProjectRepository = components['schemas']['ProjectRepository']
export type ProjectJiraLink = components['schemas']['ProjectJiraLink']
export type JiraConnection = components['schemas']['JiraConnection']

const repositoryKey = (orgId: string, projectId: string) => ['repository', orgId, projectId] as const
const projectJiraKey = (orgId: string, projectId: string) => ['project-jira', orgId, projectId] as const
const connectionKey = (orgId: string) => ['jira-connection', orgId] as const

/** A project with no repository, or a failed lookup, counts as not linked. */
export function useRepository(orgId: string, projectId: string) {
  return useQuery({
    queryKey: repositoryKey(orgId, projectId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/projects/{projectId}/repository', {
        params: { path: { orgId, projectId } },
      })
      return data!
    },
  })
}

function useRepositoryChange<T>(orgId: string, projectId: string, run: (input: T) => Promise<ProjectRepository | null>) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: run,
    onSuccess: (saved) => {
      if (saved) client.setQueryData(repositoryKey(orgId, projectId), saved)
      else client.invalidateQueries({ queryKey: repositoryKey(orgId, projectId) })
    },
  })
}

export function useLinkRepository(orgId: string, projectId: string) {
  return useRepositoryChange(orgId, projectId, async (body: { owner: string; name: string; installationId: number }) => {
    const { data } = await api.PUT('/organizations/{orgId}/projects/{projectId}/repository', {
      params: { path: { orgId, projectId } },
      body,
    })
    return data!
  })
}

export function useRecheckRepository(orgId: string, projectId: string) {
  return useRepositoryChange(orgId, projectId, async () => {
    const { data } = await api.POST('/organizations/{orgId}/projects/{projectId}/repository/recheck', {
      params: { path: { orgId, projectId } },
      body: {},
    })
    return data!
  })
}

export function useUnlinkRepository(orgId: string, projectId: string) {
  return useRepositoryChange(orgId, projectId, async () => {
    await api.DELETE('/organizations/{orgId}/projects/{projectId}/repository', {
      params: { path: { orgId, projectId } },
    })
    return null
  })
}

export function useProjectJira(orgId: string, projectId: string) {
  return useQuery({
    queryKey: projectJiraKey(orgId, projectId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/projects/{projectId}/jira', {
        params: { path: { orgId, projectId } },
      })
      return data!
    },
  })
}

export function useLinkProjectJira(orgId: string, projectId: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async (jiraProjectKey: string) => {
      const { data } = await api.PUT('/organizations/{orgId}/projects/{projectId}/jira', {
        params: { path: { orgId, projectId } },
        body: { jiraProjectKey },
      })
      return data!
    },
    onSuccess: (saved) => client.setQueryData(projectJiraKey(orgId, projectId), saved),
  })
}

export function useImportJira(orgId: string, projectId: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      const { data } = await api.POST('/organizations/{orgId}/projects/{projectId}/jira/import', {
        params: { path: { orgId, projectId } },
      })
      return data!
    },
    onSuccess: () => client.invalidateQueries({ queryKey: ['tasks', orgId] }),
  })
}

export function useJiraConnection(orgId: string) {
  return useQuery({
    queryKey: connectionKey(orgId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/jira-connection', { params: { path: { orgId } } })
      return data!
    },
  })
}

export function useConnectJira(orgId: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async (body: { siteUrl: string; accountEmail: string; apiToken: string }) => {
      const { data } = await api.PUT('/organizations/{orgId}/jira-connection', { params: { path: { orgId } }, body })
      return data!
    },
    onSuccess: (saved) => client.setQueryData(connectionKey(orgId), saved),
  })
}

export function useWorkerRunner(orgId: string) {
  return useQuery({
    queryKey: ['worker-runner', orgId],
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/worker-runner', { params: { path: { orgId } } })
      return data!
    },
  })
}
