import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type RequirementDocument = components['schemas']['RequirementDocument']
export type AiRun = components['schemas']['AiRun']
export type ClarificationQuestion = components['schemas']['ClarificationQuestion']
export type RequirementAnalysisState = components['schemas']['RequirementAnalysisState']
export type Story = components['schemas']['StoryDraft']
export type StoryUpdate = components['schemas']['StoryUpdate']
export type StoryReview = components['schemas']['StoryReview']

export interface AnalysisItem {
  text: string
  sourceQuote?: string | null
  sourceVerified?: boolean
}

export const PAGE_SIZE = 20
const POLL_MS = 1000

export const MAX_UPLOAD_BYTES = 10 * 1024 * 1024

const RUN_ERRORS: Record<string, string> = {
  RATE_LIMITED: 'The AI provider’s free-tier limit was reached. Wait a minute, then try again.',
  PROVIDER_TIMEOUT: 'The AI provider took too long to respond. Try again.',
  PROVIDER_ERROR: 'The AI provider returned an error. Try again shortly.',
  PROVIDER_BUSY: 'The AI model is busy right now. Try again in a few minutes.',
  TEXT_TOO_LONG: 'The request was too large for the AI provider’s limit, so the run stopped.',
  INVALID_OUTPUT: 'The AI returned a result that couldn’t be used, so nothing was saved. Try again.',
  SERVICE_UNAVAILABLE: 'The AI service is unavailable. Try again shortly.',
  SERVICE_BUSY: 'Too many AI runs are waiting. Try again shortly.',
  ACCESS_REVOKED: 'The person who started this run no longer has access, so nothing was saved.',
  PROJECT_ARCHIVED: 'The project was archived during this run, so nothing was saved.',
  ABANDONED: 'The server restarted during this run, so nothing was saved. Try again.',
  INPUTS_CHANGED: 'The approved stories changed as the run started, so nothing was saved. Try again.',
}

export function runErrorMessage(code: string | null) {
  return (code && RUN_ERRORS[code]) || 'The run failed and nothing was saved. Try again.'
}

const PART = /^PART_(\d+)_OF_(\d+)$/

/** What a run that works in parts is doing, or the fallback for one that does not. */
export function partProgress(step: string | null | undefined, verb: string, fallback: string) {
  const part = PART.exec(step ?? '')
  return part ? `${verb} part ${part[1]} of ${part[2]}. A free plan can pause between parts.` : fallback
}

/** Why a run failed, saying that finished parts survive when it worked in parts. */
export function partsErrorMessage(run: Pick<AiRun, 'errorCode' | 'currentStep'>) {
  const kept = PART.test(run.currentStep ?? '') ? ' Parts already finished are kept for the next try.' : ''
  return `${runErrorMessage(run.errorCode)}${kept}`
}

export const isActiveRun = (run?: Pick<AiRun, 'status'> | null) =>
  run?.status === 'QUEUED' || run?.status === 'RUNNING'

const listKey = (orgId: string, projectId: string) => ['requirements', orgId, projectId] as const
const documentKey = (orgId: string, documentId: string) =>
  ['requirement', orgId, documentId] as const
export const analysisKey = (orgId: string, documentId: string) =>
  ['requirement-analysis', orgId, documentId] as const

export function useRequirements(orgId: string, projectId: string, page: number) {
  return useQuery({
    queryKey: [...listKey(orgId, projectId), page],
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/projects/{projectId}/requirements', {
        params: { path: { orgId, projectId }, query: { page, size: PAGE_SIZE } },
      })
      return data!
    },
  })
}

export function useRequirement(orgId: string, documentId: string) {
  return useQuery({
    queryKey: documentKey(orgId, documentId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/requirements/{documentId}', {
        params: { path: { orgId, documentId } },
      })
      return data!
    },
  })
}

export function useRequirementText(orgId: string, documentId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['requirement-text', orgId, documentId],
    enabled,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/requirements/{documentId}/text', {
        params: { path: { orgId, documentId } },
      })
      return data!
    },
  })
}

export async function downloadRequirementFile(orgId: string, documentId: string, name: string) {
  const { data } = await api.GET('/organizations/{orgId}/requirements/{documentId}/file', {
    params: { path: { orgId, documentId } },
    parseAs: 'blob',
  })
  const url = URL.createObjectURL(data as unknown as Blob)
  const link = document.createElement('a')
  link.href = url
  link.download = name
  link.click()
  URL.revokeObjectURL(url)
}

export function useAnalysis(orgId: string, documentId: string) {
  return useQuery({
    queryKey: analysisKey(orgId, documentId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/requirements/{documentId}/analysis', {
        params: { path: { orgId, documentId } },
      })
      return data!
    },
  })
}

export async function uploadRequirement(
  orgId: string,
  projectId: string,
  file: File,
  approverJobRoleId?: string,
) {
  const form = new FormData()
  form.append('file', file)
  form.append('dummyDataConfirmed', 'true')
  if (approverJobRoleId) form.append('approverJobRoleId', approverJobRoleId)
  const { data } = await api.POST('/organizations/{orgId}/projects/{projectId}/requirements', {
    params: { path: { orgId, projectId } },
    // The generated body type describes the form's fields, but the request sends real FormData.
    body: form as never,
    bodySerializer: (body) => body as unknown as FormData,
  })
  return data!
}

export function useUploadRequirement(orgId: string, projectId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ file, approverJobRoleId }: { file: File; approverJobRoleId?: string }) =>
      uploadRequirement(orgId, projectId, file, approverJobRoleId),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: listKey(orgId, projectId) }),
  })
}

export function useDocumentVersions(orgId: string, documentId: string, enabled: boolean) {
  return useQuery({
    queryKey: ['requirement-versions', orgId, documentId],
    enabled,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/requirements/{documentId}/versions', {
        params: { path: { orgId, documentId } },
      })
      return data!
    },
  })
}

export function useUploadVersion(orgId: string, documentId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (file: File) => {
      const form = new FormData()
      form.append('file', file)
      form.append('dummyDataConfirmed', 'true')
      const { data } = await api.POST('/organizations/{orgId}/requirements/{documentId}/versions', {
        params: { path: { orgId, documentId } },
        // The generated body type describes the form's fields, but the request sends real FormData.
        body: form as never,
        bodySerializer: (body) => body as unknown as FormData,
      })
      return data!
    },
    // Everything shown for the document may now be out of date.
    onSuccess: () => queryClient.invalidateQueries(),
  })
}

export function useStartAnalysis(orgId: string, documentId: string) {
  return useMutation({
    mutationFn: async (fresh: boolean) => {
      const { data } = await api.POST('/organizations/{orgId}/requirements/{documentId}/analyze', {
        params: { path: { orgId, documentId }, query: { fresh } },
      })
      return { runId: data!.runId, reused: Boolean(data!.reused) }
    },
  })
}

export function useAiRun(orgId: string, runId: string | null) {
  return useQuery({
    queryKey: ['ai-run', orgId, runId],
    enabled: Boolean(runId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/ai-runs/{runId}', {
        params: { path: { orgId, runId: runId! } },
      })
      return data!
    },
    refetchInterval: (query) => (isActiveRun(query.state.data) || !query.state.data ? POLL_MS : false),
  })
}

export function useAnswerClarification(orgId: string, documentId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async ({
      questionId,
      body,
    }: {
      questionId: string
      body: components['schemas']['ClarificationUpdate']
    }) => {
      const { data } = await api.PATCH('/organizations/{orgId}/clarifications/{questionId}', {
        params: { path: { orgId, questionId } },
        body,
      })
      return data!
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: analysisKey(orgId, documentId) }),
  })
}

const storiesKey = (orgId: string, documentId: string) => ['stories', orgId, documentId] as const
const storyReviewsKey = (orgId: string, storyId: string) => ['story-reviews', orgId, storyId] as const

export function useStories(orgId: string, documentId: string) {
  return useQuery({
    queryKey: storiesKey(orgId, documentId),
    queryFn: async () => {
      // Counts and Create tasks must cover every story, so read all pages.
      const items: Story[] = []
      for (let page = 0; ; page += 1) {
        const { data } = await api.GET('/organizations/{orgId}/requirements/{documentId}/stories', {
          params: { path: { orgId, documentId }, query: { page, size: 100 } },
        })
        items.push(...data!.items)
        if (data!.items.length === 0 || items.length >= data!.totalItems) return { items }
      }
    },
  })
}

export function useCoverage(orgId: string, documentId: string) {
  return useQuery({
    // Under the stories key, so anything that changes a story also re-checks coverage.
    queryKey: [...storiesKey(orgId, documentId), 'coverage'],
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/requirements/{documentId}/coverage', {
        params: { path: { orgId, documentId } },
      })
      return data!
    },
  })
}

export function useStoryHistory(orgId: string, documentId: string) {
  return useQuery({
    queryKey: [...storiesKey(orgId, documentId), 'history'],
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/requirements/{documentId}/story-history', {
        params: { path: { orgId, documentId } },
      })
      return data!
    },
  })
}

export function useAddStory(orgId: string, documentId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (body: components['schemas']['ManualStory']) => {
      const { data } = await api.POST('/organizations/{orgId}/requirements/{documentId}/stories', {
        params: { path: { orgId, documentId } },
        body,
      })
      return data!
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: storiesKey(orgId, documentId) }),
  })
}

export function useSetDependencies(orgId: string, documentId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async ({ storyId, storyIds }: { storyId: string; storyIds: string[] }) => {
      await api.PUT('/organizations/{orgId}/stories/{storyId}/dependencies', {
        params: { path: { orgId, storyId } },
        body: { storyIds },
      })
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: storiesKey(orgId, documentId) }),
  })
}

export function useRegenerateStory(orgId: string, documentId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (storyId: string) => {
      await api.POST('/organizations/{orgId}/requirements/{documentId}/stories/regenerate', {
        params: { path: { orgId, documentId } },
        body: { storyIds: [storyId] },
      })
    },
    // The list follows the run it finds on the analysis.
    onSuccess: () => queryClient.invalidateQueries({ queryKey: analysisKey(orgId, documentId) }),
  })
}

export function useStoryReviews(orgId: string, storyId: string) {
  return useQuery({
    queryKey: storyReviewsKey(orgId, storyId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/stories/{storyId}/reviews', {
        params: { path: { orgId, storyId }, query: { size: 100 } },
      })
      return data!.items
    },
  })
}

export function useRefreshStories(orgId: string, documentId: string) {
  const queryClient = useQueryClient()
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: storiesKey(orgId, documentId) }),
      queryClient.invalidateQueries({ queryKey: analysisKey(orgId, documentId) }),
    ])
}

export function useGenerateStories(orgId: string, documentId: string) {
  return useMutation({
    mutationFn: async (fresh: boolean) => {
      const { data } = await api.POST('/organizations/{orgId}/requirements/{documentId}/stories/generate', {
        params: { path: { orgId, documentId }, query: { fresh } },
      })
      return data!
    },
  })
}

function useStoryChanged(orgId: string, documentId: string) {
  const queryClient = useQueryClient()
  return (story: Story) =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: storiesKey(orgId, documentId) }),
      queryClient.invalidateQueries({ queryKey: storyReviewsKey(orgId, story.id) }),
    ])
}

export function useUpdateStory(orgId: string, documentId: string) {
  const onSuccess = useStoryChanged(orgId, documentId)
  return useMutation({
    mutationFn: async ({ storyId, body }: { storyId: string; body: StoryUpdate }) => {
      const { data } = await api.PATCH('/organizations/{orgId}/stories/{storyId}', {
        params: { path: { orgId, storyId } },
        body,
      })
      return data!
    },
    onSuccess,
  })
}

export function useApproveStory(orgId: string, documentId: string) {
  const onSuccess = useStoryChanged(orgId, documentId)
  return useMutation({
    mutationFn: async ({ storyId, version }: { storyId: string; version: number }) => {
      const { data } = await api.POST('/organizations/{orgId}/stories/{storyId}/approve', {
        params: { path: { orgId, storyId } },
        body: { version },
      })
      return data!
    },
    onSuccess,
  })
}

export function useRejectStory(orgId: string, documentId: string) {
  const onSuccess = useStoryChanged(orgId, documentId)
  return useMutation({
    mutationFn: async ({
      storyId,
      version,
      comment,
    }: {
      storyId: string
      version: number
      comment: string
    }) => {
      const { data } = await api.POST('/organizations/{orgId}/stories/{storyId}/reject', {
        params: { path: { orgId, storyId } },
        body: { version, comment },
      })
      return data!
    },
    onSuccess,
  })
}

export function useCreateTasksFromStories(orgId: string, projectId: string, documentId: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      const { data } = await api.POST('/organizations/{orgId}/requirements/{documentId}/create-tasks', {
        params: { path: { orgId, documentId } },
      })
      return data!.created
    },
    // A failed or repeated request may still have changed stories, so always re-read them.
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: storiesKey(orgId, documentId) }),
        queryClient.invalidateQueries({ queryKey: ['tasks', orgId, projectId] }),
      ]),
  })
}
