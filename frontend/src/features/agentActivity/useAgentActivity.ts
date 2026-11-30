import { useQuery } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type AgentActivity = components['schemas']['AgentActivity']

/** Quickly while something is working, and slowly otherwise so new runs still appear. */
const BUSY_MILLIS = 3000
const IDLE_MILLIS = 15_000

export function useAgentActivity(orgId: string) {
  return useQuery({
    queryKey: ['agent-activity', orgId],
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/agent-activity', { params: { path: { orgId } } })
      return data!
    },
    refetchInterval: (query) =>
      query.state.data?.some((row) => row.status === 'QUEUED' || row.status === 'RUNNING') ? BUSY_MILLIS : IDLE_MILLIS,
  })
}
