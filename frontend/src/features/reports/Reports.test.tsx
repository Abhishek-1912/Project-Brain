import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AppLayout } from '../../components/AppLayout'
import { ASHA, BASE, json, ORG, renderAt, serve } from '../quality/testSupport'
import { ReportsPage } from './ReportsPage'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

vi.mock('../../auth/AuthProvider', () => ({
  useAuth: () => ({ user: { email: 'person@example.test' }, signOut: async () => {} }),
}))

const row = (overrides: Record<string, unknown> = {}) => ({
  projectId: crypto.randomUUID(), name: 'Alpha', status: 'ACTIVE', clientName: 'Acme', currency: 'INR',
  revenueInvoiced: '1000.00', revenueReceived: '500.00', actualCost: '200.00', marginInvoiced: '800.00',
  marginInvoicedPercent: '80.00', marginReceived: '300.00', marginReceivedPercent: '60.00', marginUnavailable: null,
  ...overrides,
})

const month = (m: string, overrides: Record<string, unknown> = {}) => ({
  month: m, revenueInvoiced: '0.00', actualCost: '0.00', result: '0.00', resultUnavailable: null, receivedInclTax: '0.00',
  otherCurrencyInvoices: 0, ...overrides,
})

function renderReports(role: 'OWNER' | 'ADMIN' | 'MEMBER' = 'OWNER') {
  renderAt(
    <Routes>
      <Route path="/orgs/:orgId/reports" element={<ReportsPage />} />
    </Routes>,
    `/orgs/${ORG}/reports`,
    role,
  )
}

describe('reports', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('shows projects in the order the server sent, with margin and percent', async () => {
    serve({
      [`GET ${BASE}/reports/projects`]: () =>
        json(200, { rate: '83.5000', rows: [row({ name: 'Alpha' }), row({ name: 'Beta', marginInvoiced: '100.00', marginInvoicedPercent: '10.00' })] }),
      [`GET ${BASE}/exchange-rate`]: () => json(200, { usdToInr: '83.5000', version: 1 }),
    })
    renderReports()
    const list = await screen.findByRole('list', { name: 'Projects by margin' })
    const items = within(list).getAllByRole('listitem')
    expect(items[0]).toHaveTextContent('Alpha')
    expect(items[0]).toHaveTextContent('80.00%')
    expect(items[1]).toHaveTextContent('Beta')
  })

  it('puts a project whose margin is unavailable in its own group with the reason', async () => {
    serve({
      [`GET ${BASE}/reports/projects`]: () =>
        json(200, { rate: null, rows: [row({ name: 'Alpha' }), row({ name: 'Dollars', currency: 'USD', marginInvoiced: null,
          marginInvoicedPercent: null, marginReceived: null, marginReceivedPercent: null, marginUnavailable: 'NOT_INR' })] }),
      [`GET ${BASE}/exchange-rate`]: () => json(200, { usdToInr: null, version: 0 }),
    })
    renderReports()
    const group = await screen.findByRole('region', { name: 'Margin not available' })
    expect(within(group).getByText('Dollars')).toBeInTheDocument()
    expect(within(group).getByText('Revenue is in USD. Margin needs rupees.')).toBeInTheDocument()
    expect(within(screen.getByRole('list', { name: 'Projects by margin' })).queryByText('Dollars')).not.toBeInTheDocument()
  })

  it('shows no revenue figures for a project in more than one currency', async () => {
    serve({
      [`GET ${BASE}/reports/projects`]: () =>
        json(200, { rate: null, rows: [row({ name: 'Mixed', revenueInvoiced: null, revenueReceived: null, marginInvoiced: null,
          marginInvoicedPercent: null, marginReceived: null, marginReceivedPercent: null, marginUnavailable: 'MIXED_CURRENCY' })] }),
      [`GET ${BASE}/exchange-rate`]: () => json(200, { usdToInr: null, version: 0 }),
    })
    renderReports()
    const group = await screen.findByRole('region', { name: 'Margin not available' })
    expect(within(group).getByText('Invoices in more than one currency. Margin needs one.')).toBeInTheDocument()
    expect(within(group).queryByText(/Invoiced/)).not.toBeInTheDocument()
  })

  it('asks the server for all projects when Active only is unticked', async () => {
    const user = userEvent.setup()
    const calls = serve({
      [`GET ${BASE}/reports/projects`]: () => json(200, { rate: null, rows: [row()] }),
      [`GET ${BASE}/exchange-rate`]: () => json(200, { usdToInr: null, version: 0 }),
    })
    renderReports()
    await screen.findByRole('list', { name: 'Projects by margin' })
    await user.click(screen.getByLabelText('Active only'))
    await vi.waitFor(() =>
      expect(calls.some((c) => c.key === `GET ${BASE}/reports/projects` && c.query.includes('activeOnly=false'))).toBe(true))
  })

  it('shows the months with a dash and the reason when the result is unavailable', async () => {
    const user = userEvent.setup()
    serve({
      [`GET ${BASE}/reports/projects`]: () => json(200, { rate: null, rows: [] }),
      [`GET ${BASE}/reports/months`]: () =>
        json(200, [month('2026-12', { resultUnavailable: 'NO_RATE', result: null, revenueInvoiced: '1000.00', otherCurrencyInvoices: 2 }), month('2026-11')]),
      [`GET ${BASE}/exchange-rate`]: () => json(200, { usdToInr: null, version: 0 }),
    })
    renderReports()
    await user.click(await screen.findByRole('tab', { name: 'Months' }))
    const table = await screen.findByRole('table', { name: 'Months' })
    expect(within(table).getByText('Set the exchange rate to include AI cost.')).toBeInTheDocument()
    expect(within(table).getByText('2026-12')).toBeInTheDocument()
    expect(screen.getByText(/2 invoices in another currency were left out/)).toBeInTheDocument()
  })

  it('says why a month has no result when invoices in another currency were left out', async () => {
    const user = userEvent.setup()
    serve({
      [`GET ${BASE}/reports/projects`]: () => json(200, { rate: '83.5000', rows: [] }),
      [`GET ${BASE}/reports/months`]: () =>
        json(200, [month('2026-12', { result: null, resultUnavailable: 'OTHER_CURRENCY', otherCurrencyInvoices: 1 })]),
      [`GET ${BASE}/exchange-rate`]: () => json(200, { usdToInr: '83.5000', version: 1 }),
    })
    renderReports()
    await user.click(await screen.findByRole('tab', { name: 'Months' }))
    const table = await screen.findByRole('table', { name: 'Months' })
    expect(within(table).getByText('Invoices in another currency this month. Result needs rupees.')).toBeInTheDocument()
  })

  it('lets only the Owner change the exchange rate and says when it is not set', async () => {
    const user = userEvent.setup()
    const calls = serve({
      [`GET ${BASE}/reports/projects`]: () => json(200, { rate: null, rows: [] }),
      [`GET ${BASE}/exchange-rate`]: () => json(200, { usdToInr: null, version: 0 }),
      [`PUT ${BASE}/exchange-rate`]: () => json(200, { usdToInr: '84.0000', version: 1 }),
    })
    renderReports('OWNER')
    expect(await screen.findByText('Exchange rate not set')).toBeInTheDocument()
    await user.type(screen.getByLabelText('Rupees per US dollar'), '84')
    await user.click(screen.getByRole('button', { name: 'Save rate' }))
    await vi.waitFor(() => expect(calls.find((c) => c.key === `PUT ${BASE}/exchange-rate`)?.body).toEqual({ usdToInr: '84', version: 0 }))
  })

  it('hides the exchange rate form from an Admin', async () => {
    serve({
      [`GET ${BASE}/reports/projects`]: () => json(200, { rate: '83.5000', rows: [] }),
      [`GET ${BASE}/exchange-rate`]: () => json(200, { usdToInr: '83.5000', version: 1 }),
    })
    renderReports('ADMIN')
    expect(await screen.findByText(/83\.5000/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save rate' })).not.toBeInTheDocument()
  })

  it('is closed to a Member', async () => {
    serve({})
    renderReports('MEMBER')
    expect(await screen.findByText('Only Owners and Admins can see reports')).toBeInTheDocument()
  })

  it.each([
    ['OWNER', true],
    ['ADMIN', true],
    ['MEMBER', false],
    ['VIEWER', false],
  ] as const)('shows %s the Reports link: %s', async (role, shown) => {
    const organization = {
      id: ORG, name: 'Acme Labs', slug: 'acme-labs', allowSelfApproval: true, role, createdBy: ASHA,
      createdAt: '2026-11-20T10:00:00Z', updatedAt: '2026-11-20T10:00:00Z', version: 0,
    }
    serve({
      [`GET ${BASE}`]: () => json(200, organization),
      [`GET ${BASE}/reviews/mine`]: () => json(200, { items: [], page: 0, size: 1, totalItems: 0 }),
      'GET /organizations': () => json(200, { items: [organization], page: 0, size: 100, totalItems: 1 }),
    })
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <MemoryRouter initialEntries={[`/orgs/${ORG}`]}>
          <Routes>
            <Route path="/orgs/:orgId" element={<AppLayout />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )
    await screen.findByRole('link', { name: 'Access tokens' })
    expect(screen.queryByRole('link', { name: 'Reports' }) !== null).toBe(shown)
  })
})
