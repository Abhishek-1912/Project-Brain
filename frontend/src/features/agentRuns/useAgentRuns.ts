import { useEffect, useRef } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ApiError, api } from '../../api/client'
import type { components } from '../../api/schema'

export type TaskContract = components['schemas']['TaskContract']
export type TaskContractInput = components['schemas']['TaskContractInput']
export type AgentRun = components['schemas']['AgentRun']
export type AgentSubmission = components['schemas']['AgentSubmission']

/** The shape inside a submission, which the API describes only as an object. */
export interface SubmissionContent {
  summary: string
  plan?: string[]
  sections?: { title: string; body: string }[]
  files?: { path: string; language?: string; content: string }[]
  testCases?: { title: string; steps?: string[]; expected: string }[]
  tasks?: { title: string; description?: string; acceptanceCriteria?: string[]; jobRole?: string }[]
}

export const RUN_STATUS: Record<AgentRun['status'], string> = {
  QUEUED: 'Waiting to start',
  RUNNING: 'Running',
  SUCCEEDED: 'Succeeded',
  FAILED: 'Failed',
  NEEDS_INPUT: 'Needs input',
  LIMIT_REACHED: 'Limit reached',
}

export const isActive = (run: Pick<AgentRun, 'status'> | undefined) =>
  run?.status === 'QUEUED' || run?.status === 'RUNNING'

const POLL_MILLIS = 3000

const contractKey = (orgId: string, taskId: string) => ['task-contract', orgId, taskId] as const
const versionsKey = (orgId: string, taskId: string) => ['task-contract-versions', orgId, taskId] as const
const runsKey = (orgId: string, taskId: string) => ['agent-runs', orgId, taskId] as const

/** null when the task has no contract yet. */
export function useContract(orgId: string, taskId: string) {
  return useQuery({
    queryKey: contractKey(orgId, taskId),
    queryFn: async () => {
      try {
        const { data } = await api.GET('/organizations/{orgId}/tasks/{taskId}/contract', {
          params: { path: { orgId, taskId } },
        })
        return data!
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return null
        throw error
      }
    },
  })
}

export function useContractVersions(orgId: string, taskId: string, enabled: boolean) {
  return useQuery({
    queryKey: versionsKey(orgId, taskId),
    enabled,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/tasks/{taskId}/contract/versions', {
        params: { path: { orgId, taskId } },
      })
      return data!
    },
  })
}

export function useSaveContract(orgId: string, taskId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: TaskContractInput) => {
      await api.PUT('/organizations/{orgId}/tasks/{taskId}/contract', { params: { path: { orgId, taskId } }, body })
    },
    onSuccess: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: contractKey(orgId, taskId) }),
        queryClient.invalidateQueries({ queryKey: versionsKey(orgId, taskId) }),
      ]),
  })
}

export function useDraftContract(orgId: string, taskId: string) {
  return useMutation({
    mutationFn: async () => {
      const { data } = await api.POST('/organizations/{orgId}/tasks/{taskId}/contract/draft', {
        params: { path: { orgId, taskId } },
      })
      return data!
    },
  })
}

/** The task's runs, newest first, asked for again while one is active. */
export function useTaskRuns(orgId: string, taskId: string) {
  return useQuery({
    queryKey: runsKey(orgId, taskId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/tasks/{taskId}/agent-runs', {
        params: { path: { orgId, taskId } },
      })
      return data!
    },
    refetchInterval: (query) => (isActive(query.state.data?.[0]) ? POLL_MILLIS : false),
  })
}

/** One run with its steps and submission. The status is part of the key, so a change of status loads it afresh. */
export function useAgentRun(orgId: string, run: AgentRun | undefined) {
  return useQuery({
    queryKey: ['agent-run', orgId, run?.id, run?.status],
    enabled: Boolean(run),
    placeholderData: (previous) => previous,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/agent-runs/{runId}', {
        params: { path: { orgId, runId: run!.id } },
      })
      return data!
    },
    refetchInterval: isActive(run) ? POLL_MILLIS : false,
  })
}

/** Calls back once when the newest run stops being active, because the server has then changed the task. */
export function useWhenRunEnds(run: AgentRun | undefined, ended: () => void) {
  const queryClient = useQueryClient()
  const wasActive = useRef(false)
  const callback = useRef(ended)
  useEffect(() => {
    callback.current = ended
  })
  const active = isActive(run)
  useEffect(() => {
    if (wasActive.current && !active) {
      callback.current()
      for (const key of ['tasks', 'task-reviews', 'reviews']) {
        void queryClient.invalidateQueries({ queryKey: [key] })
      }
    }
    wasActive.current = active
  }, [active, queryClient])
}

export function useStartRun(orgId: string, taskId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (agentId: string) => {
      await api.POST('/organizations/{orgId}/tasks/{taskId}/agent-runs', {
        params: { path: { orgId, taskId } },
        body: { agentId },
      })
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: runsKey(orgId, taskId) }),
  })
}

/** Only Owners and Admins may read spending. */
export function useBudgetState(orgId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['usage', orgId],
    enabled,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/usage', { params: { path: { orgId } } })
      return data!
    },
  })
}
