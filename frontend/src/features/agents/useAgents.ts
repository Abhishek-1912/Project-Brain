import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ApiError, api } from '../../api/client'
import type { components } from '../../api/schema'

export type Agent = components['schemas']['Agent']
export type AgentVersion = components['schemas']['AgentVersion']
export type AgentVersionInput = components['schemas']['AgentVersionInput']
export type AgentCreate = components['schemas']['AgentCreate']
export type AgentPatch = components['schemas']['AgentPatch']
export type AiModel = components['schemas']['AiModel']
export type AgentTool = components['schemas']['AgentTool']
export type OutputKind = components['schemas']['OutputKind']

/** Every tool an agent may be given. All of them only read. */
export const AGENT_TOOLS: Record<AgentTool, string> = {
  list_projects: 'List projects',
  search_knowledge: 'Search project knowledge',
  get_architecture: 'Read the approved architecture',
  list_stories: 'List approved stories',
  list_tasks: 'List tasks',
  list_job_roles: 'List job roles',
  list_notes: 'List knowledge notes',
}

export const OUTPUT_KINDS: Record<OutputKind, string> = {
  PLAN: 'Plan',
  DRAFT_CODE: 'Draft code',
  TEST_CASES: 'Test cases',
  DESIGN_NOTES: 'Design notes',
  RELEASE_STEPS: 'Release steps',
  TASK_BREAKDOWN: 'Task breakdown',
  DOCUMENT: 'Document',
  CODE_CHANGE: 'Code change (pull request)',
}

export function modelLabel(model: AiModel) {
  const price =
    model.billingTier === 'FREE'
      ? 'free'
      : `$${model.inputUsdPerMillion} in, $${model.outputUsdPerMillion} out per million tokens`
  return `${model.displayName} (${price})`
}

/** The server's message, with each refused field when it names them. */
export function failureText(error: unknown, fallback: string) {
  if (!(error instanceof ApiError)) return fallback
  const fields = Object.entries(error.problem.errors ?? {}).map(
    ([field, messages]) => `${field}: ${(messages as string[]).join(', ')}`,
  )
  return [error.message, ...fields].join(' ')
}

const agentsKey = (orgId: string) => ['agents', orgId] as const
const versionsKey = (orgId: string, agentId: string) => ['agent-versions', orgId, agentId] as const

export function useAgents(orgId: string, enabled = true) {
  return useQuery({
    queryKey: agentsKey(orgId),
    enabled,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/agents', { params: { path: { orgId } } })
      return data!
    },
  })
}

export function useAgentVersions(orgId: string, agentId: string) {
  return useQuery({
    queryKey: versionsKey(orgId, agentId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/agents/{agentId}/versions', {
        params: { path: { orgId, agentId } },
      })
      return data!
    },
  })
}

export function useAiModels(orgId: string) {
  return useQuery({
    queryKey: ['ai-models', orgId],
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/ai-models', { params: { path: { orgId } } })
      return data!
    },
  })
}

export function useCreateAgent(orgId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: AgentCreate) => {
      await api.POST('/organizations/{orgId}/agents', { params: { path: { orgId } }, body })
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: agentsKey(orgId) }),
  })
}

/**
 * Saves a changed setup as a new version, then any changed name, description or job role. The version goes first,
 * because it is the part the server is most likely to refuse.
 */
export function useSaveAgent(orgId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async ({ agentId, version, patch }: { agentId: string; version?: AgentVersionInput; patch?: AgentPatch }) => {
      const path = { orgId, agentId }
      if (version) {
        await api.POST('/organizations/{orgId}/agents/{agentId}/versions', { params: { path }, body: version })
      }
      if (patch) {
        await api.PATCH('/organizations/{orgId}/agents/{agentId}', { params: { path }, body: patch })
      }
    },
    onSettled: (_data, _error, { agentId }) =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: agentsKey(orgId) }),
        queryClient.invalidateQueries({ queryKey: versionsKey(orgId, agentId) }),
      ]),
  })
}
