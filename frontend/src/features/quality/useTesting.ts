import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type TestRound = components['schemas']['TestRound']
export type TestCase = components['schemas']['TestCase']
export type CaseResult = TestCase['result']
export type TestingQueueItem = components['schemas']['TestingQueueItem']
export type CaseInput = components['schemas']['TestCaseCreate']
export type SignOff = components['schemas']['TestSignOff']

/** The task's version is part of the key, so a change to the task loads its rounds again. */
export function useTestRounds(orgId: string, taskId: string, version: number, polling: boolean) {
  return useQuery({
    queryKey: ['test-rounds', orgId, taskId, version],
    placeholderData: (previous) => previous,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/tasks/{taskId}/test-rounds', {
        params: { path: { orgId, taskId } },
      })
      return data!
    },
    refetchInterval: polling ? 3000 : false,
  })
}

export function useTestingQueue(orgId: string, size = 100) {
  return useQuery({
    queryKey: ['testing-queue', orgId, size],
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/reviews/testing', {
        params: { path: { orgId }, query: { page: 0, size } },
      })
      return data!
    },
  })
}

/** Every write refreshes the rounds, even a refused one, because the refusal means they changed. */
export function useTestingActions(orgId: string, taskId: string) {
  const queryClient = useQueryClient()
  const refresh = (...keys: string[]) =>
    Promise.all(keys.map((key) => queryClient.invalidateQueries({ queryKey: [key] })))
  const onSettled = () => refresh('test-rounds')
  const path = { orgId, taskId }

  return {
    addCase: useMutation({
      mutationFn: async (body: CaseInput) => {
        await api.POST('/organizations/{orgId}/tasks/{taskId}/test-rounds/current/cases', {
          params: { path },
          body,
        })
      },
      onSettled,
    }),
    editCase: useMutation({
      mutationFn: async ({ caseId, body }: { caseId: string; body: components['schemas']['TestCasePatch'] }) => {
        await api.PATCH('/organizations/{orgId}/tasks/{taskId}/test-rounds/current/cases/{caseId}', {
          params: { path: { ...path, caseId } },
          body,
        })
      },
      onSettled,
    }),
    deleteCase: useMutation({
      mutationFn: async (caseId: string) => {
        await api.DELETE('/organizations/{orgId}/tasks/{taskId}/test-rounds/current/cases/{caseId}', {
          params: { path: { ...path, caseId } },
        })
      },
      onSettled,
    }),
    setResult: useMutation({
      mutationFn: async ({ caseId, result, note }: { caseId: string; result: CaseResult; note: string | null }) => {
        await api.PUT('/organizations/{orgId}/tasks/{taskId}/test-rounds/current/cases/{caseId}/result', {
          params: { path: { ...path, caseId } },
          body: { result, note },
        })
      },
      onSettled,
    }),
    signOff: useMutation({
      mutationFn: async (body: SignOff) => {
        await api.POST('/organizations/{orgId}/tasks/{taskId}/test-rounds/current/sign-off', {
          params: { path },
          body,
        })
      },
      onSettled: () => refresh('test-rounds', 'testing-queue', 'tasks', 'task-reviews', 'reviews', 'pull-request'),
    }),
    runQaAgent: useMutation({
      mutationFn: async () => {
        await api.POST('/organizations/{orgId}/tasks/{taskId}/test-rounds/current/qa-run', {
          params: { path },
        })
      },
      onSettled: () => refresh('agent-runs', 'test-rounds'),
    }),
  }
}
