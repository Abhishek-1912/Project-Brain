import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type PortalProject = components['schemas']['PortalProject']
export type PortalProjectDetail = components['schemas']['PortalProjectDetail']

const keys = {
  clients: ['portal', 'clients'] as const,
  projects: (clientId: string) => ['portal', clientId, 'projects'] as const,
  project: (clientId: string, projectId: string) => ['portal', clientId, 'project', projectId] as const,
}

/** The clients the signed-in person can open in the portal. Empty when the request fails. */
export function usePortalClients() {
  return useQuery({
    queryKey: keys.clients,
    queryFn: async () => {
      try {
        const { data } = await api.GET('/portal/clients')
        return data ?? []
      } catch {
        return []
      }
    },
  })
}

export function usePortalProjects(clientId: string) {
  return useQuery({
    queryKey: keys.projects(clientId),
    queryFn: async () => {
      const { data } = await api.GET('/portal/clients/{clientId}/projects', { params: { path: { clientId } } })
      return data!
    },
  })
}

export function usePortalProject(clientId: string, projectId: string) {
  return useQuery({
    queryKey: keys.project(clientId, projectId),
    queryFn: async () => {
      const { data } = await api.GET('/portal/clients/{clientId}/projects/{projectId}', {
        params: { path: { clientId, projectId } },
      })
      return data!
    },
  })
}

/** Every decision, saved or refused, reloads the project, so the page shows what is true now. */
function useDecision<T>(clientId: string, projectId: string, run: (body: T) => Promise<unknown>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: run,
    onSettled: () => queryClient.invalidateQueries({ queryKey: keys.project(clientId, projectId) }),
  })
}

export function useDecideScope(clientId: string, projectId: string) {
  return useDecision(
    clientId,
    projectId,
    async ({ versionId, ...body }: { versionId: string; decision: 'APPROVE' | 'REQUEST_CHANGES'; number: number; comment?: string }) => {
      await api.POST('/portal/clients/{clientId}/scope-versions/{versionId}/decision', {
        params: { path: { clientId, versionId } },
        body,
      })
    },
  )
}

export function useDecideRelease(clientId: string, projectId: string) {
  return useDecision(
    clientId,
    projectId,
    async ({ acceptanceId, ...body }: { acceptanceId: string; decision: 'ACCEPT' | 'REPORT_PROBLEM'; comment?: string }) => {
      await api.POST('/portal/clients/{clientId}/release-acceptances/{acceptanceId}/decision', {
        params: { path: { clientId, acceptanceId } },
        body,
      })
    },
  )
}
