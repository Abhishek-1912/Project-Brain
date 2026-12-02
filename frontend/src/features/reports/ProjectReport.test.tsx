import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { BASE, json, ORG, PROJECT, renderAt, serve } from '../quality/testSupport'
import { ProjectReportPage } from './ProjectReportPage'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

vi.mock('../../auth/AuthProvider', () => ({
  useAuth: () => ({ user: { email: 'person@example.test' }, signOut: async () => {} }),
}))

const line = (kind: string, estimated: string | null, actual: string | null, over = false) => ({
  kind, estimated, actual, difference: estimated && actual ? String((Number(actual) - Number(estimated)).toFixed(2)) : null,
  overEstimate: over,
})

const report = (overrides: Record<string, unknown> = {}) => ({
  projectId: PROJECT, name: 'Alpha', status: 'ACTIVE', clientName: 'Acme',
  revenue: { currency: 'INR', invoiced: '2000.00', received: '1180.00', receivedExTax: '1000.00' },
  costs: [line('DEVELOPER', '100.00', '150.00', true), line('INFRASTRUCTURE', '1000.00', '500.00'), line('AI', null, '0.00'),
    line('OTHER', null, '33.00')],
  aiCostUsd: '0.000000', rate: '83.5000', actualCostTotal: '683.00', marginInvoiced: '1317.00', marginInvoicedPercent: '65.85',
  marginReceived: '317.00', marginReceivedPercent: '31.70', marginUnavailable: null, ...overrides,
})

const entry = (overrides: Record<string, unknown> = {}) => ({
  id: crypto.randomUUID(), projectId: PROJECT, incurredOn: '2026-12-01', kind: 'DEVELOPER', note: 'Build', hours: null,
  hourlyRate: null, amount: '150.00', version: 0, ...overrides,
})

function routes(extra: Record<string, () => Response> = {}, rep: object = report(), entries: object[] = [], estimates: object = {
  developer: null, infrastructure: null, ai: null, version: 2 }) {
  return serve({
    [`GET ${BASE}/reports/projects/${PROJECT}`]: () => json(200, rep),
    [`GET ${BASE}/projects/${PROJECT}/cost-entries`]: () => json(200, entries),
    [`GET ${BASE}/projects/${PROJECT}/estimates`]: () => json(200, estimates),
    ...extra,
  })
}

function renderDetail() {
  renderAt(
    <Routes>
      <Route path="/orgs/:orgId/reports/projects/:projectId" element={<ProjectReportPage />} />
    </Routes>,
    `/orgs/${ORG}/reports/projects/${PROJECT}`,
  )
}

describe('project report', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('shows Over estimate only on the kind that is over, and the tax note', async () => {
    routes()
    renderDetail()
    const table = await screen.findByRole('table', { name: 'Costs' })
    const rows = within(table).getAllByRole('row')
    const developer = rows.find((r) => within(r).queryByText('Developer'))!
    const infrastructure = rows.find((r) => within(r).queryByText('Infrastructure'))!
    expect(within(developer).getByText('Over estimate')).toBeInTheDocument()
    expect(within(infrastructure).queryByText('Over estimate')).not.toBeInTheDocument()
    expect(screen.getByText('Tax is not counted as revenue.')).toBeInTheDocument()
    expect(screen.getByText(/Margin on invoiced revenue/)).toHaveTextContent('65.85%')
  })

  it('shows the reason instead of revenue figures for a project in more than one currency', async () => {
    routes({}, report({
      revenue: { currency: 'INR', invoiced: null, received: null, receivedExTax: null }, marginInvoiced: null,
      marginInvoicedPercent: null, marginReceived: null, marginReceivedPercent: null, marginUnavailable: 'MIXED_CURRENCY',
    }))
    renderDetail()
    const revenue = await screen.findByRole('region', { name: 'Revenue' })
    expect(within(revenue).getByText('Invoices in more than one currency. Margin needs one.')).toBeInTheDocument()
    expect(within(revenue).queryByText(/Invoiced \(before tax\)/)).not.toBeInTheDocument()
  })

  it('explains the AI cost with and without an exchange rate', async () => {
    routes({}, report({
      aiCostUsd: '2.000000', rate: null, marginInvoiced: null, marginInvoicedPercent: null, marginReceived: null,
      marginReceivedPercent: null, marginUnavailable: 'NO_RATE', costs: [line('DEVELOPER', null, '0.00'), line('INFRASTRUCTURE', null, '0.00'),
        line('AI', '100.00', null), line('OTHER', null, '0.00')],
    }))
    renderDetail()
    expect(await screen.findByText('no comparison until the rate is set')).toBeInTheDocument()
    expect(screen.getAllByText('Set the exchange rate to include AI cost.').length).toBeGreaterThan(0)
  })

  it('works out a developer entry from hours and rate while typing, and sends no amount', async () => {
    const user = userEvent.setup()
    const calls = routes({ [`POST ${BASE}/projects/${PROJECT}/cost-entries`]: () => json(201, entry()) })
    renderDetail()
    const form = await screen.findByRole('form', { name: 'Cost entry' })
    await user.type(within(form).getByLabelText('Note'), 'Build')
    await user.type(within(form).getByLabelText('Hours'), '33.33')
    await user.type(within(form).getByLabelText('Hourly rate'), '750.50')
    const amount = within(form).getByLabelText('Amount')
    expect(amount).toBeDisabled()
    expect(amount).toHaveValue('25014.17')
    await user.click(within(form).getByRole('button', { name: 'Add entry' }))
    const post = calls.find((c) => c.key === `POST ${BASE}/projects/${PROJECT}/cost-entries`)
    expect(post?.body).toMatchObject({ kind: 'DEVELOPER', note: 'Build', hours: '33.33', hourlyRate: '750.50' })
    expect(post?.body).not.toHaveProperty('amount')
  })

  it('offers hours and rate only for developer time', async () => {
    const user = userEvent.setup()
    routes()
    renderDetail()
    const form = await screen.findByRole('form', { name: 'Cost entry' })
    expect(within(form).getByLabelText('Hours')).toBeInTheDocument()
    await user.selectOptions(within(form).getByLabelText('Kind'), 'INFRASTRUCTURE')
    expect(within(form).queryByLabelText('Hours')).not.toBeInTheDocument()
    expect(within(form).queryByLabelText('Hourly rate')).not.toBeInTheDocument()
  })

  it('shows the server message when an entry is refused', async () => {
    const user = userEvent.setup()
    routes({
      [`POST ${BASE}/projects/${PROJECT}/cost-entries`]: () =>
        json(422, { title: 'Unprocessable', status: 422, detail: 'Give an amount, or hours and a rate.' }),
    })
    renderDetail()
    const form = await screen.findByRole('form', { name: 'Cost entry' })
    await user.type(within(form).getByLabelText('Note'), 'Thing')
    await user.click(within(form).getByRole('button', { name: 'Add entry' }))
    expect(await within(form).findByRole('alert')).toHaveTextContent('Give an amount, or hours and a rate.')
  })

  it('lists entries with the hours and rate and deletes one', async () => {
    const user = userEvent.setup()
    const e = entry({ hours: '40.00', hourlyRate: '800.00', amount: '32000.00', note: 'December work' })
    const calls = routes({ [`DELETE ${BASE}/cost-entries/${e.id}`]: () => new Response(null, { status: 204 }) }, report(), [e])
    renderDetail()
    const list = await screen.findByRole('list', { name: 'Cost entries' })
    expect(within(list).getByText(/December work/)).toBeInTheDocument()
    expect(within(list).getByText(/40 h × ₹800/)).toBeInTheDocument()
    await user.click(within(list).getByRole('button', { name: 'Delete December work' }))
    expect(calls.some((c) => c.key === `DELETE ${BASE}/cost-entries/${e.id}`)).toBe(true)
  })

  it('saves only the estimates that were filled, with the version', async () => {
    const user = userEvent.setup()
    const calls = routes({
      [`PUT ${BASE}/projects/${PROJECT}/estimates`]: () => json(200, { developer: '100.00', infrastructure: null, ai: null, version: 3 }),
    })
    renderDetail()
    await user.type(await screen.findByLabelText('Developer estimate'), '100')
    await user.click(screen.getByRole('button', { name: 'Save estimates' }))
    const put = calls.find((c) => c.key === `PUT ${BASE}/projects/${PROJECT}/estimates`)
    expect(put?.body).toEqual({ developer: '100', version: 2 })
  })
})
