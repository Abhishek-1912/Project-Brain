import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../api/client'
import type { components } from '../../api/schema'

export type PortalContract = components['schemas']['PortalContract']
export type PortalInvoice = components['schemas']['PortalInvoice']
export type PaymentOrder = components['schemas']['PaymentOrder']

const keys = {
  contracts: (clientId: string, projectId?: string) => ['portal', clientId, 'contracts', projectId ?? 'ALL'] as const,
  invoices: (clientId: string, projectId?: string) => ['portal', clientId, 'invoices', projectId ?? 'ALL'] as const,
  invoice: (clientId: string, id: string) => ['portal', clientId, 'invoice', id] as const,
}

export function usePortalContracts(clientId: string, projectId?: string) {
  return useQuery({
    queryKey: keys.contracts(clientId, projectId),
    queryFn: async () => {
      const { data } = await api.GET('/portal/clients/{clientId}/contracts', {
        params: { path: { clientId }, query: projectId ? { projectId } : {} },
      })
      return data!
    },
  })
}

export function useDecideContract(clientId: string, projectId?: string) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (input: { contractId: string; decision: 'ACCEPT' | 'REQUEST_CHANGES'; number: number; comment?: string }) => {
      const { data } = await api.POST('/portal/clients/{clientId}/contracts/{contractId}/decision', {
        params: { path: { clientId, contractId: input.contractId } },
        body: { decision: input.decision, number: input.number, ...(input.comment ? { comment: input.comment } : {}) },
      })
      return data!
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: keys.contracts(clientId, projectId) }),
  })
}

export function usePortalInvoices(clientId: string, projectId?: string) {
  return useQuery({
    queryKey: keys.invoices(clientId, projectId),
    queryFn: async () => {
      const { data } = await api.GET('/portal/clients/{clientId}/invoices', {
        params: { path: { clientId }, query: projectId ? { projectId } : {} },
      })
      return data!
    },
  })
}

export function usePortalInvoice(clientId: string, invoiceId: string) {
  return useQuery({
    queryKey: keys.invoice(clientId, invoiceId),
    queryFn: async () => {
      const { data } = await api.GET('/portal/clients/{clientId}/invoices/{invoiceId}', {
        params: { path: { clientId, invoiceId } },
      })
      return data!
    },
  })
}

export function useCreatePaymentOrder(clientId: string, invoiceId: string) {
  return useMutation({
    mutationFn: async () => {
      const { data } = await api.POST('/portal/clients/{clientId}/invoices/{invoiceId}/payment-orders', {
        params: { path: { clientId, invoiceId } },
      })
      return data!
    },
  })
}
