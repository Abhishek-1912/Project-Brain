import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type Pipeline = components['schemas']['RequirementPipeline']

/** {@code changed} moves whenever the page's other data does, so the steps are read again. */
export function usePipeline(orgId: string, documentId: string, changed: string) {
  return useQuery({
    queryKey: ['requirement-pipeline', orgId, documentId, changed],
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/requirements/{documentId}/pipeline', {
        params: { path: { orgId, documentId } },
      })
      return data!
    },
    placeholderData: keepPreviousData,
  })
}

/** Why a run can't start yet, or null when it can or the state isn't known. The server decides either way. */
export function blockedReason(pipeline: Pipeline | undefined, stage: Pipeline['stages'][number]['stage']) {
  const found = pipeline?.stages?.find((item) => item.stage === stage)
  return found?.state === 'BLOCKED' ? found.reason : null
}
