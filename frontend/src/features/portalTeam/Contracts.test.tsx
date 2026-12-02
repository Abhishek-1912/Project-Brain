import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { MyReviewsPage } from '../reviews/MyReviewsPage'
import { BASE, json, ORG, page, PROJECT, PROJECT_PATH, renderAt, serve } from '../quality/testSupport'
import { ProjectClientPage } from './ProjectClientPage'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

const SCOPE = 'eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee'
const CONTRACT = 'ffffffff-ffff-4fff-8fff-ffffffffffff'
const MILESTONE = 'ffffffff-ffff-4fff-8fff-000000000001'
const INVOICE = '88888888-8888-4888-8888-888888888888'

const contract = (status: string, overrides: Record<string, unknown> = {}) => ({
  id: CONTRACT, clientId: crypto.randomUUID(), projectId: PROJECT, scopeVersionId: SCOPE, proposalId: null,
  number: status === 'DRAFT' ? null : 1, title: 'Website build', startsOn: null, currency: 'INR',
  ownershipTerms: 'Own', confidentialityTerms: 'Secret', paymentTerms: 'Pay', total: '1500.00', seller: null,
  buyer: null, status, sentAt: null, withdrawnAt: null, decidedByName: null, decidedAt: null, decisionComment: null,
  milestones: [{ id: MILESTONE, position: 1, title: 'Design', amount: '1500.00', dueOn: null, dueNote: null, invoiceId: null }],
  version: 0, ...overrides,
})

function tab(contracts: unknown[], extra: Record<string, () => Response> = {}) {
  return serve({
    [`GET ${PROJECT_PATH}/client`]: () => json(200, { id: crypto.randomUUID(), name: 'Acme' }),
    [`GET ${PROJECT_PATH}/scope-versions`]: () =>
      json(200, { versions: [{ id: SCOPE, number: 1, summary: 'Scope', stories: [], status: 'APPROVED',
        sentAt: '2026-11-28T10:00:00Z', decidedByName: 'Asha', decidedAt: '2026-11-29T10:00:00Z', decisionComment: null }],
      hasPortalAccess: true }),
    [`GET ${BASE}/contracts`]: () => json(200, contracts),
    ...extra,
  })
}

function renderTab(role: 'OWNER' | 'ADMIN' = 'OWNER') {
  renderAt(
    <Routes>
      <Route path="/orgs/:orgId/projects/:projectId/client" element={<ProjectClientPage />} />
    </Routes>,
    `/orgs/${ORG}/projects/${PROJECT}/client`,
    role,
  )
}

describe('contracts', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('adds up milestones while drafting a contract', async () => {
    const user = userEvent.setup()
    tab([])
    renderTab()
    await user.click(await screen.findByRole('button', { name: 'New contract' }))
    const form = screen.getByRole('form', { name: 'New contract' })
    await user.type(within(form).getByLabelText('Milestone 1 amount'), '500')
    await user.click(within(form).getByRole('button', { name: 'Add milestone' }))
    await user.type(within(form).getByLabelText('Milestone 2 amount'), '1000.50')
    expect(within(form).getByText(/Total before tax/)).toHaveTextContent('1,500.50')
  })

  it('hides Send from an Admin', async () => {
    tab([contract('DRAFT')])
    renderTab('ADMIN')
    const list = await screen.findByRole('region', { name: 'Contracts' })
    expect(await within(list).findByText('Website build')).toBeInTheDocument()
    expect(within(list).queryByRole('button', { name: 'Send to client' })).not.toBeInTheDocument()
  })

  it('offers Create invoice only on an accepted contract, then shows the invoice', async () => {
    const user = userEvent.setup()
    const calls = tab([contract('ACCEPTED'), contract('SENT', { id: crypto.randomUUID(), number: 2,
      milestones: [{ id: crypto.randomUUID(), position: 1, title: 'Later', amount: '10.00', dueOn: null, dueNote: null, invoiceId: null }] })],
    { [`POST ${BASE}/contracts/${CONTRACT}/milestones/${MILESTONE}/invoice`]: () => json(201, { id: INVOICE }) })
    renderTab()
    const list = await screen.findByRole('region', { name: 'Contracts' })
    const buttons = await within(list).findAllByRole('button', { name: 'Create invoice' })
    expect(buttons).toHaveLength(1)
    await user.click(buttons[0])
    expect(calls.some((c) => c.key === `POST ${BASE}/contracts/${CONTRACT}/milestones/${MILESTONE}/invoice`)).toBe(true)
  })

  it('links an invoiced milestone to its invoice', async () => {
    tab([contract('ACCEPTED', { milestones: [{ id: MILESTONE, position: 1, title: 'Design', amount: '1500.00', dueOn: null,
      dueNote: null, invoiceId: INVOICE }] })])
    renderTab()
    expect(await screen.findByRole('link', { name: 'View invoice' })).toHaveAttribute('href', `/orgs/${ORG}/billing/invoices/${INVOICE}`)
  })

  it('shows contract changes and online payments on My reviews', async () => {
    serve({
      [`GET ${BASE}/reviews`]: () => page([]),
      [`GET ${BASE}/client-decisions`]: () =>
        json(200, [
          { type: 'CONTRACT_CHANGES', projectId: PROJECT, projectName: 'Portal', clientName: 'Acme', title: 'Contract 1', decidedAt: '2026-11-29T10:00:00Z' },
          { type: 'ONLINE_PAYMENT', projectId: PROJECT, projectName: 'Portal', clientName: 'Acme', title: 'Online payment for INV-2026-0001', decidedAt: '2026-11-29T10:00:00Z' },
        ]),
    })
    renderAt(<Routes><Route path="/orgs/:orgId/reviews" element={<MyReviewsPage />} /></Routes>, `/orgs/${ORG}/reviews`)
    expect(await screen.findByText('Contract changes asked for: Contract 1')).toBeInTheDocument()
    expect(screen.getByText('Paid online: Online payment for INV-2026-0001')).toBeInTheDocument()
  })
})
