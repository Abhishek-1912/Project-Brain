import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { BASE, json, ORG, renderAt, serve } from '../quality/testSupport'
import { CommercialPage } from './CommercialPage'
import { QuotationPrint } from './CommercialPrint'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

const OPP = '55555555-5555-4555-8555-555555555555'
const QUOTE = '66666666-6666-4666-8666-666666666666'

const quotation = (overrides: Record<string, unknown> = {}) => ({
  id: QUOTE, opportunityId: OPP, number: null, title: 'Website build', currency: 'INR', validUntil: '2099-12-31',
  notes: null, taxLabel: 'GST', taxPercent: '18.00', subtotal: '1000.00', taxAmount: '180.00', total: '1180.00',
  status: 'DRAFT', expired: false, revisedFromId: null, sentAt: null, outcomeAt: null,
  lines: [{ position: 1, description: 'Build', quantity: '1.00', unitPrice: '1000.00', amount: '1000.00' }],
  version: 0, ...overrides,
})

function renderPage(role: 'OWNER' | 'MEMBER' = 'OWNER') {
  renderAt(
    <Routes>
      <Route path="/orgs/:orgId/crm/opportunities/:opportunityId/commercial" element={<CommercialPage />} />
    </Routes>,
    `/orgs/${ORG}/crm/opportunities/${OPP}/commercial`,
    role,
  )
}

describe('quotations and proposals', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('works out totals live while writing a quotation', async () => {
    const user = userEvent.setup()
    const calls = serve({
      [`GET ${BASE}/quotations`]: () => json(200, []),
      [`GET ${BASE}/proposals`]: () => json(200, []),
      [`POST ${BASE}/quotations`]: () => json(201, quotation()),
    })
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'New quotation' }))
    const form = screen.getByRole('form', { name: 'New quotation' })
    await user.type(within(form).getByLabelText('Title'), 'Website build')
    await user.type(within(form).getByLabelText('Line 1 description'), 'Design')
    await user.clear(within(form).getByLabelText('Line 1 quantity'))
    await user.type(within(form).getByLabelText('Line 1 quantity'), '2.5')
    await user.type(within(form).getByLabelText('Line 1 unit price'), '333.33')
    await user.type(within(form).getByLabelText('Tax label'), 'GST')
    await user.type(within(form).getByLabelText('Tax percent'), '18')
    const totals = within(form).getByLabelText('Totals')
    expect(totals).toHaveTextContent('833.33')
    expect(totals).toHaveTextContent('150.00')
    expect(totals).toHaveTextContent('983.33')
    await user.click(within(form).getByRole('button', { name: 'Save draft' }))
    const post = calls.find((c) => c.key === `POST ${BASE}/quotations`)
    expect(post?.body).toMatchObject({ opportunityId: OPP, lines: [{ description: 'Design', quantity: '2.5', unitPrice: '333.33' }] })
  })

  it('shows sent quotations without an Edit button and marks expired ones', async () => {
    serve({
      [`GET ${BASE}/quotations`]: () =>
        json(200, [quotation({ status: 'SENT', number: 'QUO-2026-0001', expired: true, validUntil: '2020-01-01' })]),
      [`GET ${BASE}/proposals`]: () => json(200, []),
    })
    renderPage()
    const list = await screen.findByRole('region', { name: 'Quotations' })
    expect(await within(list).findByText('QUO-2026-0001')).toBeInTheDocument()
    expect(within(list).getByText('Expired')).toBeInTheDocument()
    expect(within(list).queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument()
    expect(within(list).getByRole('button', { name: 'Revise' })).toBeInTheDocument()
  })

  it('shows the server message when a proposal has no pricing', async () => {
    const user = userEvent.setup()
    serve({
      [`GET ${BASE}/quotations`]: () => json(200, []),
      [`GET ${BASE}/proposals`]: () =>
        json(200, [{ id: 'p1', opportunityId: OPP, quotationId: null, title: 'Proposal', scopeSummary: null, deliverables: [],
          timeline: [], technicalApproach: null, status: 'DRAFT', revisedFromId: null, sentAt: null, outcomeAt: null,
          quotation: null, version: 0 }]),
      [`POST ${BASE}/proposals/p1/send`]: () =>
        json(422, { title: 'Unprocessable', status: 422, detail: 'Add pricing before sending this proposal.' }),
    })
    renderPage()
    const list = await screen.findByRole('region', { name: 'Proposals' })
    await user.click(await within(list).findByRole('button', { name: 'Send' }))
    expect(await within(list).findByRole('alert')).toHaveTextContent('Add pricing before sending this proposal.')
  })

  it('is closed to people without commercial access', async () => {
    serve({})
    renderPage('MEMBER')
    expect(await screen.findByText('Only Owners and Admins can see quotations and proposals')).toBeInTheDocument()
  })

  it('prints a quotation with its lines and total', async () => {
    serve({ [`GET ${BASE}/quotations/${QUOTE}`]: () => json(200, quotation({ number: 'QUO-2026-0002', status: 'SENT' })) })
    renderAt(
      <Routes>
        <Route path="/orgs/:orgId/print/quotations/:id" element={<QuotationPrint />} />
      </Routes>,
      `/orgs/${ORG}/print/quotations/${QUOTE}`,
    )
    expect(await screen.findByText(/QUO-2026-0002/)).toBeInTheDocument()
    expect(screen.getByText('Build')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Print or save as PDF' })).toBeInTheDocument()
  })
})
