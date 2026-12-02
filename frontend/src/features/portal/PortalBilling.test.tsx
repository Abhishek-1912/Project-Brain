import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { json, renderAt, serve } from '../quality/testSupport'
import { PortalContracts } from './PortalContracts'
import { PortalInvoiceDetailPage } from './PortalInvoiceDetail'
import { PortalInvoicesPage } from './PortalInvoices'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

const CLIENT = '44444444-4444-4444-8444-444444444444'
const PROJECT = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
const CONTRACT = 'ffffffff-ffff-4fff-8fff-ffffffffffff'
const INVOICE = '88888888-8888-4888-8888-888888888888'
const P = `/portal/clients/${CLIENT}`

const contract = (overrides: Record<string, unknown> = {}) => ({
  id: CONTRACT, projectId: PROJECT, number: 3, title: 'Website build', startsOn: null, currency: 'INR',
  ownershipTerms: 'You own it once paid.', confidentialityTerms: 'Private.', paymentTerms: 'Pay in 15 days.',
  total: '1500.00', seller: { name: 'Dummy Studio' }, buyer: { name: 'Acme' }, status: 'SENT', sentAt: '2026-12-01T10:00:00Z',
  decidedByName: null, decidedAt: null, decisionComment: null,
  milestones: [{ position: 1, title: 'Design', amount: '1500.00', dueOn: null, dueNote: 'On delivery' }],
  ...overrides,
})

const invoice = (overrides: Record<string, unknown> = {}) => ({
  id: INVOICE, projectId: PROJECT, number: 'INV-2026-0001', currency: 'INR', issueDate: '2026-12-01', dueDate: '2026-12-16',
  notes: null, taxLabel: null, taxPercent: null, subtotal: '1000.00', taxAmount: '0.00', total: '1000.00',
  amountPaid: '0.00', amountDue: '1000.00', overdue: false, seller: { name: 'Dummy Studio', paymentInstructions: 'Bank: Dummy' },
  buyer: { name: 'Acme' }, status: 'SENT',
  lines: [{ position: 1, description: 'Support', quantity: '1.00', unitPrice: '1000.00', amount: '1000.00' }],
  payments: [], ...overrides,
})

describe('portal contracts and invoices', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('accepts a contract naming the number the contact saw', async () => {
    const user = userEvent.setup()
    const calls = serve({
      [`GET ${P}/contracts`]: () => json(200, [contract()]),
      [`POST ${P}/contracts/${CONTRACT}/decision`]: () => json(200, contract({ status: 'ACCEPTED' })),
    })
    renderAt(<PortalContracts clientId={CLIENT} projectId={PROJECT} />, '/')
    const section = await screen.findByRole('region', { name: 'Contracts' })
    expect(await within(section).findByText('Pay in 15 days.')).toBeInTheDocument()
    await user.click(within(section).getByRole('button', { name: 'Accept contract' }))
    expect(calls.find((c) => c.key === `POST ${P}/contracts/${CONTRACT}/decision`)?.body).toEqual({ decision: 'ACCEPT', number: 3 })
  })

  it('needs a comment to ask for changes, and explains a stale contract', async () => {
    const user = userEvent.setup()
    serve({
      [`GET ${P}/contracts`]: () => json(200, [contract()]),
      [`POST ${P}/contracts/${CONTRACT}/decision`]: () =>
        json(409, { title: 'Conflict', status: 409, detail: 'This contract changed. Reload to see the latest version.' }),
    })
    renderAt(<PortalContracts clientId={CLIENT} projectId={PROJECT} />, '/')
    const section = await screen.findByRole('region', { name: 'Contracts' })
    await user.click(await within(section).findByRole('button', { name: 'Ask for changes' }))
    const send = within(section).getByRole('button', { name: 'Send request' })
    expect(send).toBeDisabled()
    await user.type(within(section).getByLabelText('What needs to change'), 'Split the milestone')
    await user.click(send)
    expect(await within(section).findByRole('alert')).toHaveTextContent('This contract changed. Reload to see the latest version.')
  })

  it('lists invoices with the amount due and an overdue badge', async () => {
    serve({ [`GET ${P}/invoices`]: () => json(200, [invoice({ overdue: true })]) })
    renderAt(<Routes><Route path="/portal/clients/:clientId/invoices" element={<PortalInvoicesPage />} /></Routes>, `${P}/invoices`)
    expect(await screen.findByText('INV-2026-0001')).toBeInTheDocument()
    expect(screen.getByText('Overdue')).toBeInTheDocument()
    expect(screen.getByText(/1,000\.00 due/)).toBeInTheDocument()
  })

  it('explains that online payment is not set up', async () => {
    const user = userEvent.setup()
    serve({
      [`GET ${P}/invoices/${INVOICE}`]: () => json(200, invoice()),
      [`POST ${P}/invoices/${INVOICE}/payment-orders`]: () =>
        json(503, { title: 'Service Unavailable', status: 503, detail: 'Online payment is not set up yet.', code: 'PAYMENTS_NOT_CONFIGURED' }),
    })
    renderAt(<Routes><Route path="/portal/clients/:clientId/invoices/:invoiceId" element={<PortalInvoiceDetailPage />} /></Routes>,
      `${P}/invoices/${INVOICE}`)
    expect(await screen.findByText('Bank: Dummy')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Pay' }))
    expect(await screen.findByText('Online payment is not set up yet. Please use the payment instructions on the invoice.'))
      .toBeInTheDocument()
  })

  it('shows no Pay button on a paid invoice', async () => {
    serve({ [`GET ${P}/invoices/${INVOICE}`]: () => json(200, invoice({ status: 'PAID', amountPaid: '1000.00', amountDue: '0.00' })) })
    renderAt(<Routes><Route path="/portal/clients/:clientId/invoices/:invoiceId" element={<PortalInvoiceDetailPage />} /></Routes>,
      `${P}/invoices/${INVOICE}`)
    expect(await screen.findByText(/INV-2026-0001/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Pay' })).not.toBeInTheDocument()
  })
})
