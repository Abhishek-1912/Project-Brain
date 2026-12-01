import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type Invoice = components['schemas']['Invoice']
export type InvoiceCreate = components['schemas']['InvoiceCreate']
export type InvoiceEdit = components['schemas']['InvoiceEdit']
export type ManualPayment = components['schemas']['ManualPayment']
export type BillingSettings = components['schemas']['BillingSettings']
export type Contract = components['schemas']['Contract']
export type ContractCreate = components['schemas']['ContractCreate']
export type ContractEdit = components['schemas']['ContractEdit']
export type InvoiceStatus = Invoice['status']

const keys = {
  all: (orgId: string) => ['billing', orgId] as const,
  invoices: (orgId: string, filters: object) => ['billing', orgId, 'invoices', filters] as const,
  invoice: (orgId: string, id: string) => ['billing', orgId, 'invoice', id] as const,
  settings: (orgId: string) => ['billing', orgId, 'settings'] as const,
  gateway: (orgId: string) => ['billing', orgId, 'gateway'] as const,
  contracts: (orgId: string, filters: object) => ['billing', orgId, 'contracts', filters] as const,
}

/** Any billing or contract change refreshes every billing list, which keeps the hooks simple. */
function useBillingMutation<T, R>(orgId: string, run: (body: T) => Promise<R>) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: run,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.all(orgId) }),
  })
}

export type InvoiceFilters = { clientId?: string; projectId?: string; status?: InvoiceStatus; overdue?: boolean }

export function useInvoices(orgId: string, filters: InvoiceFilters = {}) {
  return useQuery({
    queryKey: keys.invoices(orgId, filters),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/invoices', { params: { path: { orgId }, query: filters } })
      return data!
    },
  })
}

export function useInvoice(orgId: string, id: string) {
  return useQuery({
    queryKey: keys.invoice(orgId, id),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/invoices/{id}', { params: { path: { orgId, id } } })
      return data!
    },
  })
}

export function useCreateInvoice(orgId: string) {
  return useBillingMutation(orgId, async (body: InvoiceCreate) => {
    const { data } = await api.POST('/organizations/{orgId}/invoices', { params: { path: { orgId } }, body })
    return data!
  })
}

export function useUpdateInvoice(orgId: string, id: string) {
  return useBillingMutation(orgId, async (body: InvoiceEdit) => {
    const { data } = await api.PUT('/organizations/{orgId}/invoices/{id}', { params: { path: { orgId, id } }, body })
    return data!
  })
}

export function useInvoiceAction(orgId: string, id: string) {
  return useBillingMutation(orgId, async ({ action, reason }: { action: 'send' | 'cancel' | 'delete'; reason?: string }) => {
    const path = { orgId, id }
    if (action === 'delete') {
      await api.DELETE('/organizations/{orgId}/invoices/{id}', { params: { path } })
      return null
    }
    if (action === 'send') return (await api.POST('/organizations/{orgId}/invoices/{id}/send', { params: { path } })).data!
    return (await api.POST('/organizations/{orgId}/invoices/{id}/cancel', { params: { path }, body: { reason: reason ?? '' } })).data!
  })
}

export function useRecordPayment(orgId: string, id: string) {
  return useBillingMutation(orgId, async (body: ManualPayment) => {
    const { data } = await api.POST('/organizations/{orgId}/invoices/{id}/payments', { params: { path: { orgId, id } }, body })
    return data!
  })
}

export function useVoidPayment(orgId: string) {
  return useBillingMutation(orgId, async ({ paymentId, reason }: { paymentId: string; reason: string }) => {
    const { data } = await api.POST('/organizations/{orgId}/payments/{paymentId}/void', {
      params: { path: { orgId, paymentId } },
      body: { reason },
    })
    return data!
  })
}

export function useBillingSettings(orgId: string) {
  return useQuery({
    queryKey: keys.settings(orgId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/billing-settings', { params: { path: { orgId } } })
      return data!
    },
  })
}

export function useSaveBillingSettings(orgId: string) {
  return useBillingMutation(orgId, async (body: BillingSettings) => {
    const { data } = await api.PUT('/organizations/{orgId}/billing-settings', { params: { path: { orgId } }, body })
    return data!
  })
}

export function usePaymentGateway(orgId: string) {
  return useQuery({
    queryKey: keys.gateway(orgId),
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/payment-gateway', { params: { path: { orgId } } })
      return data!
    },
  })
}

export function useContracts(orgId: string, filters: { projectId?: string; clientId?: string }, enabled = true) {
  return useQuery({
    queryKey: keys.contracts(orgId, filters),
    enabled,
    retry: false,
    queryFn: async () => {
      const { data } = await api.GET('/organizations/{orgId}/contracts', { params: { path: { orgId }, query: filters } })
      return data!
    },
  })
}

export function useSaveContract(orgId: string) {
  return useBillingMutation(orgId, async (input: { id?: string; create?: ContractCreate; edit?: ContractEdit }) => {
    if (input.id && input.edit) {
      const { data } = await api.PUT('/organizations/{orgId}/contracts/{id}', { params: { path: { orgId, id: input.id } }, body: input.edit })
      return data!
    }
    const { data } = await api.POST('/organizations/{orgId}/contracts', { params: { path: { orgId } }, body: input.create! })
    return data!
  })
}

export function useContractAction(orgId: string) {
  return useBillingMutation(orgId, async ({ id, action }: { id: string; action: 'send' | 'withdraw' | 'delete' }) => {
    const path = { orgId, id }
    if (action === 'delete') {
      await api.DELETE('/organizations/{orgId}/contracts/{id}', { params: { path } })
      return null
    }
    if (action === 'send') return (await api.POST('/organizations/{orgId}/contracts/{id}/send', { params: { path } })).data!
    return (await api.POST('/organizations/{orgId}/contracts/{id}/withdraw', { params: { path } })).data!
  })
}

export function useInvoiceMilestone(orgId: string) {
  return useBillingMutation(orgId, async ({ contractId, milestoneId }: { contractId: string; milestoneId: string }) => {
    const { data } = await api.POST('/organizations/{orgId}/contracts/{contractId}/milestones/{milestoneId}/invoice', {
      params: { path: { orgId, contractId, milestoneId } },
    })
    return data!
  })
}
