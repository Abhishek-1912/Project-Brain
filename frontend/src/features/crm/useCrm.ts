import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, ApiError } from '../../api/client'
import type { components } from '../../api/schema'

export type Lead = components['schemas']['Lead']
export type LeadStatus = Lead['status']
export type LeadDetail = components['schemas']['LeadDetail']
export type Client = components['schemas']['Client']
export type ClientSummary = components['schemas']['ClientSummary']
export type ClientDetail = components['schemas']['ClientDetail']
export type Contact = components['schemas']['Contact']
export type Opportunity = components['schemas']['Opportunity']
export type FollowUp = components['schemas']['FollowUp']
export type LeadEdit = components['schemas']['LeadEdit']
export type ContactCreate = components['schemas']['ContactCreate']
export type OpportunityCreate = components['schemas']['OpportunityCreate']
export type OpportunityEdit = components['schemas']['OpportunityEdit']
export type FollowUpCreate = components['schemas']['FollowUpCreate']

export const LEAD_STATUS_LABELS: Record<LeadStatus, string> = {
  NEW: 'New',
  CONTACTED: 'Contacted',
  QUALIFIED: 'Qualified',
  WON: 'Won',
  LOST: 'Lost',
}

export const FOLLOW_UP_KINDS: Record<FollowUp['kind'], string> = {
  CALL: 'Call',
  EMAIL: 'Email',
  MEETING: 'Meeting',
  NOTE: 'Note',
}

/** The problem code a conflict carries, such as CLIENT_NAME_TAKEN. */
export function problemCode(error: unknown) {
  return error instanceof ApiError ? (error.problem as { code?: string }).code : undefined
}

export function errorText(error: unknown, fallback: string) {
  return error ? (error instanceof ApiError ? error.message : fallback) : null
}

const crmKeys = {
  all: (orgId: string) => ['crm', orgId] as const,
  leads: (orgId: string, status?: LeadStatus) => ['crm', orgId, 'leads', status ?? 'ALL'] as const,
  lead: (orgId: string, leadId: string) => ['crm', orgId, 'lead', leadId] as const,
  clients: (orgId: string) => ['crm', orgId, 'clients'] as const,
  client: (orgId: string, clientId: string) => ['crm', orgId, 'client', clientId] as const,
  access: (orgId: string, clientId: string) => ['crm', orgId, 'access', clientId] as const,
}

/** Any CRM change refreshes every CRM list, which keeps the hooks simple. */
function useCrmMutation<T, R>(orgId: string, run: (body: T) => Promise<R>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: run,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: crmKeys.all(orgId) }),
  })
}

export function useLeads(orgId: string, status?: LeadStatus) {
  return useQuery({
    queryKey: crmKeys.leads(orgId, status),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/leads', {
        params: { path: { orgId }, query: status ? { status } : {} },
      })
      return data!
    },
  })
}

export function useLead(orgId: string, leadId: string) {
  return useQuery({
    queryKey: crmKeys.lead(orgId, leadId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/leads/{leadId}', {
        params: { path: { orgId, leadId } },
      })
      return data!
    },
  })
}

export function useCreateLead(orgId: string) {
  return useCrmMutation(orgId, async (body: components['schemas']['LeadCreate']) => {
    const { data } = await api.POST('/organizations/{orgId}/leads', { params: { path: { orgId } }, body })
    return data!
  })
}

export function useUpdateLead(orgId: string, leadId: string) {
  return useCrmMutation(orgId, async (body: LeadEdit) => {
    const { data } = await api.PATCH('/organizations/{orgId}/leads/{leadId}', {
      params: { path: { orgId, leadId } },
      body,
    })
    return data!
  })
}

export function useConvertLead(orgId: string, leadId: string) {
  return useCrmMutation(orgId, async (body: { clientName?: string; existingClientId?: string }) => {
    const { data } = await api.POST('/organizations/{orgId}/leads/{leadId}/convert', {
      params: { path: { orgId, leadId } },
      body,
    })
    return data!
  })
}

export function useClients(orgId: string) {
  return useQuery({
    queryKey: crmKeys.clients(orgId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/clients', { params: { path: { orgId } } })
      return data!
    },
  })
}

export function useClient(orgId: string, clientId: string) {
  return useQuery({
    queryKey: crmKeys.client(orgId, clientId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/clients/{clientId}', {
        params: { path: { orgId, clientId } },
      })
      return data!
    },
  })
}

export function useCreateClient(orgId: string) {
  return useCrmMutation(orgId, async (body: components['schemas']['ClientCreate']) => {
    const { data } = await api.POST('/organizations/{orgId}/clients', { params: { path: { orgId } }, body })
    return data!
  })
}

export function useUpdateClient(orgId: string, clientId: string) {
  return useCrmMutation(orgId, async (body: components['schemas']['ClientEdit']) => {
    const { data } = await api.PATCH('/organizations/{orgId}/clients/{clientId}', {
      params: { path: { orgId, clientId } },
      body,
    })
    return data!
  })
}

export function useAddContact(orgId: string, clientId: string) {
  return useCrmMutation(orgId, async (body: ContactCreate) => {
    const { data } = await api.POST('/organizations/{orgId}/clients/{clientId}/contacts', {
      params: { path: { orgId, clientId } },
      body,
    })
    return data!
  })
}

export function useUpdateContact(orgId: string) {
  return useCrmMutation(orgId, async ({ contactId, ...body }: components['schemas']['ContactEdit'] & { contactId: string }) => {
    const { data } = await api.PATCH('/organizations/{orgId}/contacts/{contactId}', {
      params: { path: { orgId, contactId } },
      body,
    })
    return data!
  })
}

export function useDeleteContact(orgId: string) {
  return useCrmMutation(orgId, async (contactId: string) => {
    await api.DELETE('/organizations/{orgId}/contacts/{contactId}', { params: { path: { orgId, contactId } } })
  })
}

export function useLinkProject(orgId: string, clientId: string) {
  return useCrmMutation(orgId, async (projectId: string) => {
    await api.POST('/organizations/{orgId}/clients/{clientId}/projects', {
      params: { path: { orgId, clientId } },
      body: { projectId },
    })
  })
}

export function useUnlinkProject(orgId: string, clientId: string) {
  return useCrmMutation(orgId, async (projectId: string) => {
    await api.DELETE('/organizations/{orgId}/clients/{clientId}/projects/{projectId}', {
      params: { path: { orgId, clientId, projectId } },
    })
  })
}

export function useCreateOpportunity(orgId: string) {
  return useCrmMutation(orgId, async (body: OpportunityCreate) => {
    const { data } = await api.POST('/organizations/{orgId}/opportunities', { params: { path: { orgId } }, body })
    return data!
  })
}

export function useUpdateOpportunity(orgId: string) {
  return useCrmMutation(orgId, async ({ opportunityId, ...body }: OpportunityEdit & { opportunityId: string }) => {
    const { data } = await api.PATCH('/organizations/{orgId}/opportunities/{opportunityId}', {
      params: { path: { orgId, opportunityId } },
      body,
    })
    return data!
  })
}

export function useLogFollowUp(orgId: string) {
  return useCrmMutation(orgId, async (body: FollowUpCreate) => {
    const { data } = await api.POST('/organizations/{orgId}/follow-ups', { params: { path: { orgId } }, body })
    return data!
  })
}

export function usePortalAccess(orgId: string, clientId: string) {
  return useQuery({
    queryKey: crmKeys.access(orgId, clientId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/clients/{clientId}/portal-access', {
        params: { path: { orgId, clientId } },
      })
      return data!
    },
  })
}

export function useInviteContact(orgId: string) {
  return useCrmMutation(orgId, async (contactId: string) => {
    const { data } = await api.POST('/organizations/{orgId}/contacts/{contactId}/portal-invites', {
      params: { path: { orgId, contactId } },
    })
    return data!
  })
}

export function useCancelInvite(orgId: string) {
  return useCrmMutation(orgId, async (inviteId: string) => {
    await api.POST('/organizations/{orgId}/portal-invites/{inviteId}/cancel', {
      params: { path: { orgId, inviteId } },
    })
  })
}

export function useRevokePortalAccess(orgId: string) {
  return useCrmMutation(orgId, async (contactId: string) => {
    await api.DELETE('/organizations/{orgId}/contacts/{contactId}/portal-access', {
      params: { path: { orgId, contactId } },
    })
  })
}

/** The link a contact opens to accept. The token stays in the fragment, so it never reaches a server log. */
export function portalInviteLink(token: string) {
  return `${window.location.origin}/portal/invite#token=${token}`
}

/** Today in the browser's time zone, as YYYY-MM-DD, for comparing follow-up dates. */
export function today() {
  const now = new Date()
  const month = String(now.getMonth() + 1).padStart(2, '0')
  const day = String(now.getDate()).padStart(2, '0')
  return `${now.getFullYear()}-${month}-${day}`
}
