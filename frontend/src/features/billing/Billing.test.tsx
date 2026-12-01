import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { BASE, json, ORG, PROJECT, renderAt, serve } from '../quality/testSupport'
import { BillingSettingsPage } from './BillingSettingsPage'
import { InvoiceDetailPage } from './InvoiceDetail'
import { InvoicePrint } from './InvoicePrint'
import { InvoicesPage } from './InvoicesPage'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

const CLIENT = '44444444-4444-4444-8444-444444444444'
const INVOICE = '88888888-8888-4888-8888-888888888888'
const PAYMENT = '99999999-9999-4999-8999-999999999999'

const invoice = (overrides: Record<string, unknown> = {}) => ({
  id: INVOICE, clientId: CLIENT, projectId: PROJECT, contractId: null, milestoneId: null, number: 'INV-2026-0001',
  currency: 'INR', issueDate: '2026-12-01', dueDate: '2026-12-16', notes: null, taxLabel: 'GST', taxPercent: '18.00',
  subtotal: '1000.00', taxAmount: '180.00', total: '1180.00', amountPaid: '0.00', amountDue: '1180.00', overdue: false,
  overpaid: false, seller: { name: 'Dummy Studio', address: '1 Test Street', taxId: null, paymentInstructions: 'Bank: Dummy' },
  buyer: { name: 'Acme', address: null, taxId: null, paymentInstructions: null }, status: 'SENT',
  sentAt: '2026-12-01T10:00:00Z', cancelledAt: null, cancelReason: null,
  lines: [{ position: 1, description: 'Support', quantity: '1.00', unitPrice: '1000.00', amount: '1000.00' }],
  payments: [], version: 1, ...overrides,
})

const clients = [{ id: CLIENT, name: 'Acme', status: 'ACTIVE', contactCount: 1, projectCount: 1, version: 0 }]

function renderDetail(role: 'OWNER' | 'ADMIN' = 'OWNER') {
  renderAt(
    <Routes>
      <Route path="/orgs/:orgId/billing/invoices/:invoiceId" element={<InvoiceDetailPage />} />
    </Routes>,
    `/orgs/${ORG}/billing/invoices/${INVOICE}`,
    role,
  )
}

describe('billing', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('lists invoices with badges and filters by overdue', async () => {
    const user = userEvent.setup()
    const calls = serve({
      [`GET ${BASE}/invoices`]: () => json(200, [invoice({ overdue: true }), invoice({ id: 'x', number: 'INV-2026-0002', overpaid: true, status: 'PAID' })]),
      [`GET ${BASE}/clients`]: () => json(200, clients),
    })
    renderAt(<Routes><Route path="/orgs/:orgId/billing/invoices" element={<InvoicesPage />} /></Routes>, `/orgs/${ORG}/billing/invoices`)
    expect(await screen.findByText('INV-2026-0001')).toBeInTheDocument()
    expect(screen.getByText('Overdue')).toBeInTheDocument()
    expect(screen.getByText('Overpaid')).toBeInTheDocument()
    expect(screen.getAllByText('Acme').length).toBeGreaterThan(0)
    await user.click(screen.getByLabelText('Overdue only'))
    expect(calls.some((c) => c.key === `GET ${BASE}/invoices` && c.query.includes('overdue=true'))).toBe(true)
  })

  it('shows the server message when a payment is more than the amount due', async () => {
    const user = userEvent.setup()
    serve({
      [`GET ${BASE}/invoices/${INVOICE}`]: () => json(200, invoice()),
      [`POST ${BASE}/invoices/${INVOICE}/payments`]: () =>
        json(422, { title: 'Unprocessable', status: 422, detail: 'This is more than the amount due.' }),
    })
    renderDetail()
    const form = await screen.findByRole('form', { name: 'Record payment' })
    await user.type(within(form).getByLabelText('Amount'), '5000')
    await user.click(within(form).getByRole('button', { name: 'Record payment' }))
    expect(await within(form).findByRole('alert')).toHaveTextContent('This is more than the amount due.')
  })

  it('lets only the Owner void a payment and cancel', async () => {
    const paid = invoice({
      status: 'PAID', amountPaid: '1180.00', amountDue: '0.00',
      payments: [{ id: PAYMENT, amount: '1180.00', method: 'UPI', receivedOn: '2026-12-01', reference: null, note: null,
        gateway: null, voided: false, voidReason: null, createdAt: '2026-12-01T10:00:00Z' }],
    })
    serve({ [`GET ${BASE}/invoices/${INVOICE}`]: () => json(200, paid) })
    renderDetail('ADMIN')
    expect(await screen.findByText('UPI')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Void' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Cancel invoice' })).not.toBeInTheDocument()
  })

  it('asks the Owner for a reason before cancelling', async () => {
    const user = userEvent.setup()
    const calls = serve({
      [`GET ${BASE}/invoices/${INVOICE}`]: () => json(200, invoice()),
      [`POST ${BASE}/invoices/${INVOICE}/cancel`]: () => json(200, invoice({ status: 'CANCELLED' })),
    })
    renderDetail('OWNER')
    await user.click(await screen.findByRole('button', { name: 'Cancel invoice' }))
    await user.type(screen.getByLabelText('Reason'), 'Sent twice')
    await user.click(screen.getByRole('button', { name: 'Confirm cancel' }))
    const post = calls.find((c) => c.key === `POST ${BASE}/invoices/${INVOICE}/cancel`)
    expect(post?.body).toEqual({ reason: 'Sent twice' })
  })

  it('shows settings read-only to an Admin, with the online payment state', async () => {
    serve({
      [`GET ${BASE}/billing-settings`]: () =>
        json(200, { legalName: 'Dummy Studio', address: null, taxId: null, paymentInstructions: null, defaultCurrency: 'INR',
          defaultTaxLabel: null, defaultTaxPercent: null, paymentTermsDays: 15, version: 1 }),
      [`GET ${BASE}/payment-gateway`]: () => json(200, { configured: false, name: 'none' }),
    })
    renderAt(<Routes><Route path="/orgs/:orgId/billing/settings" element={<BillingSettingsPage />} /></Routes>,
      `/orgs/${ORG}/billing/settings`, 'ADMIN')
    expect(await screen.findByDisplayValue('Dummy Studio')).toBeDisabled()
    expect(screen.queryByRole('button', { name: 'Save settings' })).not.toBeInTheDocument()
    expect(await screen.findByText('Online payment: not set up')).toBeInTheDocument()
  })

  it('prints an invoice with its number and the copied buyer', async () => {
    serve({ [`GET ${BASE}/invoices/${INVOICE}`]: () => json(200, invoice()) })
    renderAt(<Routes><Route path="/orgs/:orgId/print/invoices/:id" element={<InvoicePrint />} /></Routes>,
      `/orgs/${ORG}/print/invoices/${INVOICE}`)
    expect(await screen.findByText(/INV-2026-0001/)).toBeInTheDocument()
    expect(screen.getByText('Acme')).toBeInTheDocument()
    expect(screen.getByText('Bank: Dummy')).toBeInTheDocument()
  })
})
