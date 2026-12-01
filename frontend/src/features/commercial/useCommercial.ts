import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type Quotation = components['schemas']['Quotation']
export type QuotationCreate = components['schemas']['QuotationCreate']
export type QuotationEdit = components['schemas']['QuotationEdit']
export type Proposal = components['schemas']['Proposal']
export type ProposalCreate = components['schemas']['ProposalCreate']
export type ProposalEdit = components['schemas']['ProposalEdit']
export type Outcome = components['schemas']['Outcome']['outcome']

const keys = {
  all: (orgId: string) => ['commercial', orgId] as const,
  quotations: (orgId: string, opportunityId: string) => ['commercial', orgId, 'quotations', opportunityId] as const,
  proposals: (orgId: string, opportunityId: string) => ['commercial', orgId, 'proposals', opportunityId] as const,
  quotation: (orgId: string, id: string) => ['commercial', orgId, 'quotation', id] as const,
  proposal: (orgId: string, id: string) => ['commercial', orgId, 'proposal', id] as const,
}

function useCommercialMutation<T, R>(orgId: string, run: (body: T) => Promise<R>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: run,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.all(orgId) }),
  })
}

export function useQuotations(orgId: string, opportunityId: string) {
  return useQuery({
    queryKey: keys.quotations(orgId, opportunityId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/quotations', {
        params: { path: { orgId }, query: { opportunityId } },
      })
      return data!
    },
  })
}

export function useQuotation(orgId: string, id: string) {
  return useQuery({
    queryKey: keys.quotation(orgId, id),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/quotations/{id}', { params: { path: { orgId, id } } })
      return data!
    },
  })
}

export function useProposals(orgId: string, opportunityId: string) {
  return useQuery({
    queryKey: keys.proposals(orgId, opportunityId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/proposals', {
        params: { path: { orgId }, query: { opportunityId } },
      })
      return data!
    },
  })
}

export function useProposal(orgId: string, id: string) {
  return useQuery({
    queryKey: keys.proposal(orgId, id),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/proposals/{id}', { params: { path: { orgId, id } } })
      return data!
    },
  })
}

export function useSaveQuotation(orgId: string) {
  return useCommercialMutation(orgId, async (input: { id?: string; create?: QuotationCreate; edit?: QuotationEdit }) => {
    if (input.id && input.edit) {
      const { data } = await api.PUT('/organizations/{orgId}/quotations/{id}', {
        params: { path: { orgId, id: input.id } },
        body: input.edit,
      })
      return data!
    }
    const { data } = await api.POST('/organizations/{orgId}/quotations', { params: { path: { orgId } }, body: input.create! })
    return data!
  })
}

export function useSaveProposal(orgId: string) {
  return useCommercialMutation(orgId, async (input: { id?: string; create?: ProposalCreate; edit?: ProposalEdit }) => {
    if (input.id && input.edit) {
      const { data } = await api.PUT('/organizations/{orgId}/proposals/{id}', {
        params: { path: { orgId, id: input.id } },
        body: input.edit,
      })
      return data!
    }
    const { data } = await api.POST('/organizations/{orgId}/proposals', { params: { path: { orgId } }, body: input.create! })
    return data!
  })
}

type QuotationAction = 'send' | 'revise' | 'record-outcome' | 'delete'

export function useQuotationAction(orgId: string) {
  return useCommercialMutation(orgId, async ({ id, action, outcome }: { id: string; action: QuotationAction; outcome?: Outcome }) => {
    const path = { orgId, id }
    if (action === 'delete') {
      await api.DELETE('/organizations/{orgId}/quotations/{id}', { params: { path } })
      return null
    }
    if (action === 'send') return (await api.POST('/organizations/{orgId}/quotations/{id}/send', { params: { path } })).data!
    if (action === 'revise') return (await api.POST('/organizations/{orgId}/quotations/{id}/revise', { params: { path } })).data!
    return (await api.POST('/organizations/{orgId}/quotations/{id}/record-outcome', { params: { path }, body: { outcome: outcome! } })).data!
  })
}

type ProposalAction = QuotationAction | 'withdraw'

export function useProposalAction(orgId: string) {
  return useCommercialMutation(orgId, async ({ id, action, outcome }: { id: string; action: ProposalAction; outcome?: Outcome }) => {
    const path = { orgId, id }
    if (action === 'delete') {
      await api.DELETE('/organizations/{orgId}/proposals/{id}', { params: { path } })
      return null
    }
    if (action === 'send') return (await api.POST('/organizations/{orgId}/proposals/{id}/send', { params: { path } })).data!
    if (action === 'revise') return (await api.POST('/organizations/{orgId}/proposals/{id}/revise', { params: { path } })).data!
    if (action === 'withdraw') return (await api.POST('/organizations/{orgId}/proposals/{id}/withdraw', { params: { path } })).data!
    return (await api.POST('/organizations/{orgId}/proposals/{id}/record-outcome', { params: { path }, body: { outcome: outcome! } })).data!
  })
}
