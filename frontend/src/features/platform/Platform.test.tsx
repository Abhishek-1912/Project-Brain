import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AppLayout } from '../../components/AppLayout'
import { ASHA, BASE, json, ORG, renderAt, serve, type Handler } from '../quality/testSupport'
import { PlatformPage } from './PlatformPage'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

vi.mock('../../auth/AuthProvider', () => ({
  useAuth: () => ({ user: { email: 'operator@example.test' }, signOut: async () => {} }),
}))

const BETA = '22222222-2222-4222-8222-222222222222'

const organization = (overrides: Record<string, unknown> = {}) => ({
  organizationId: BETA, name: 'Beta Works', slug: 'beta-works', createdAt: '2026-11-01T10:00:00Z',
  owners: [{ name: 'Ravi Kumar', email: 'ravi@example.test' }], planKey: 'STARTER', status: 'TRIAL',
  trialEndsAt: '2026-12-10T18:29:59Z', limitOverrides: { projects: 10, members: null }, version: 3,
  usage: { members: 2, pendingInvites: 1, projects: 3, agentRunsThisMonth: 12, storageMb: '40.5', integrations: 1,
    aiCostUsdThisMonth: '1.25' },
  ...overrides,
})

const plan = (overrides: Record<string, unknown> = {}) => ({
  key: 'STARTER', name: 'Starter', active: true, priceMonthly: '999.00', priceYearly: null, members: 3, projects: 3,
  aiMonthlyUsd: '5.00', aiMonthlyTokens: 2000000, agentRunsPerMonth: 50, storageMb: 500, integrations: 1,
  concurrentCodingRuns: 1, version: 2, ...overrides,
})

const operatorRoutes = (routes: Record<string, Handler> = {}) =>
  serve({
    'GET /platform/me': () => json(200, { operator: true }),
    'GET /platform/organizations': () => json(200, [organization()]),
    'GET /platform/plans': () => json(200, [plan(), plan({ key: 'TEAM', name: 'Team', version: 0 })]),
    ...routes,
  })

const renderConsole = () =>
  renderAt(
    <Routes>
      <Route path="/platform" element={<PlatformPage />} />
    </Routes>,
    '/platform',
  )

const lastBody = (calls: ReturnType<typeof serve>, key: string) => calls.filter((call) => call.key === key).at(-1)?.body

describe('platform link', () => {
  afterEach(() => vi.unstubAllGlobals())

  it.each([
    [200, true],
    [404, false],
  ])('when the me call answers %s the link shows: %s', async (status, shown) => {
    const org = {
      id: ORG, name: 'Acme Labs', slug: 'acme-labs', allowSelfApproval: true, role: 'OWNER', createdBy: ASHA,
      createdAt: '2026-11-20T10:00:00Z', updatedAt: '2026-11-20T10:00:00Z', version: 0,
    }
    const calls = serve({
      [`GET ${BASE}`]: () => json(200, org),
      'GET /organizations': () => json(200, { items: [org], page: 0, size: 100, totalItems: 1 }),
      'GET /platform/me': () => (status === 200 ? json(200, { operator: true }) : json(404, { title: 'Not Found', status: 404 })),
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
    await vi.waitFor(() => expect(calls.some((call) => call.key === 'GET /platform/me')).toBe(true))
    if (shown) expect(await screen.findByRole('link', { name: 'Platform' })).toHaveAttribute('href', '/platform')
    else {
      await new Promise((resolve) => setTimeout(resolve, 20))
      expect(screen.queryByRole('link', { name: 'Platform' })).not.toBeInTheDocument()
    }
  })
})

describe('platform console', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('shows Not found. to someone who is not an operator', async () => {
    const calls = serve({})
    renderConsole()
    expect(await screen.findByText('Not found.')).toBeInTheDocument()
    expect(calls.map((call) => call.key)).toEqual(['GET /platform/me'])
  })

  it('lists organizations with usage and the Owner, and filters by status and plan', async () => {
    const calls = operatorRoutes()
    renderConsole()
    const table = await screen.findByRole('table', { name: 'Organizations' })
    const row = within(table).getByRole('row', { name: /Beta Works/ })
    expect(row).toHaveTextContent('Ravi Kumar')
    expect(row).toHaveTextContent('ravi@example.test')
    expect(row).toHaveTextContent('2 (1 invited)')
    expect(row).toHaveTextContent('40.5 MB')
    expect(row).toHaveTextContent('$1.25')
    await userEvent.selectOptions(screen.getByLabelText('Status'), 'SUSPENDED')
    await userEvent.selectOptions(screen.getByLabelText('Plan'), 'TEAM')
    await vi.waitFor(() =>
      expect(calls.filter((call) => call.key === 'GET /platform/organizations').at(-1)?.query).toBe('?status=SUSPENDED&plan=TEAM'),
    )
  })

  it('saves a change with the version, plan, status and overrides', async () => {
    const calls = operatorRoutes({ [`PUT /platform/organizations/${BETA}/subscription`]: () => new Response(null, { status: 204 }) })
    renderConsole()
    await userEvent.click(await screen.findByRole('button', { name: 'Change Beta Works' }))
    const panel = await screen.findByRole('dialog', { name: 'Beta Works' })
    await userEvent.selectOptions(within(panel).getByLabelText('Plan'), 'TEAM')
    await userEvent.selectOptions(within(panel).getByLabelText('Status'), 'ACTIVE')
    // A blank field uses the plan; Unlimited sends null.
    await userEvent.clear(within(panel).getByLabelText('Projects override'))
    await userEvent.click(within(panel).getByLabelText('Storage (MB) unlimited'))
    await userEvent.type(within(panel).getByLabelText('Integrations override'), '5')
    await userEvent.type(within(panel).getByLabelText('Note'), 'Moved to Team after the call')
    await userEvent.click(within(panel).getByRole('button', { name: 'Save' }))
    await vi.waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(lastBody(calls, `PUT /platform/organizations/${BETA}/subscription`)).toEqual({
      planKey: 'TEAM', status: 'ACTIVE', trialEndsAt: '2026-12-10T23:59:59+05:30',
      overrides: { members: null, storageMb: null, integrations: 5 }, note: 'Moved to Team after the call', version: 3,
    })
  })

  it('shows the message when someone else changed it first', async () => {
    operatorRoutes({
      [`PUT /platform/organizations/${BETA}/subscription`]: () =>
        json(409, { title: 'Conflict', status: 409, detail: 'This was changed by someone else. Reload and try again.' }),
    })
    renderConsole()
    await userEvent.click(await screen.findByRole('button', { name: 'Change Beta Works' }))
    const panel = await screen.findByRole('dialog', { name: 'Beta Works' })
    await userEvent.click(within(panel).getByRole('button', { name: 'Save' }))
    expect(await within(panel).findByRole('alert')).toHaveTextContent('This was changed by someone else. Reload and try again.')
  })

  it('sends an empty plan limit as unlimited', async () => {
    const calls = operatorRoutes({ 'PUT /platform/plans/STARTER': () => new Response(null, { status: 204 }) })
    renderConsole()
    await userEvent.click(await screen.findByRole('tab', { name: 'Plans' }))
    const form = await screen.findByRole('form', { name: 'Starter plan' })
    await userEvent.clear(within(form).getByLabelText('Members'))
    await userEvent.clear(within(form).getByLabelText('Projects'))
    await userEvent.type(within(form).getByLabelText('Projects'), '4')
    await userEvent.click(within(form).getByRole('button', { name: 'Save Starter' }))
    await vi.waitFor(() => expect(lastBody(calls, 'PUT /platform/plans/STARTER')).toBeDefined())
    expect(lastBody(calls, 'PUT /platform/plans/STARTER')).toMatchObject({
      name: 'Starter', active: true, members: null, projects: 4, aiMonthlyUsd: '5.00', priceMonthly: '999.00',
      priceYearly: null, version: 2,
    })
  })

  it('shows the server message when the trial length is 0 days', async () => {
    operatorRoutes({
      'GET /platform/settings': () => json(200, { organizationsOpen: true, trialDays: 14, maxTrialOrgsPerUser: 1, version: 1 }),
      'PUT /platform/settings': () =>
        json(422, { title: 'Unprocessable', status: 422, detail: 'Trial days must be between 1 and 365.' }),
    })
    renderConsole()
    await userEvent.click(await screen.findByRole('tab', { name: 'Settings' }))
    const days = await screen.findByLabelText('Trial length in days')
    await userEvent.clear(days)
    await userEvent.type(days, '0')
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Trial days must be between 1 and 365.')
  })

  it('lists audit actions without any note text', async () => {
    operatorRoutes({
      'GET /platform/audit': () =>
        json(200, [
          { id: crypto.randomUUID(), actorId: ASHA, actorEmail: 'operator@example.test', action: 'PLATFORM_SUBSCRIPTION_CHANGED',
            targetOrganizationId: BETA, metadata: { oldPlan: 'STARTER', newPlan: 'TEAM', note: 'secret call notes' },
            createdAt: '2026-12-02T10:00:00Z' },
          { id: crypto.randomUUID(), actorId: ASHA, actorEmail: 'operator@example.test', action: 'PLATFORM_ORGANIZATIONS_VIEWED',
            targetOrganizationId: null, metadata: {}, createdAt: '2026-12-02T09:00:00Z' },
        ]),
    })
    renderConsole()
    await userEvent.click(await screen.findByRole('tab', { name: 'Audit' }))
    const table = await screen.findByRole('table', { name: 'Platform audit' })
    expect(within(table).getByText('Changed a subscription')).toBeInTheDocument()
    expect(within(table).getByText('Opened the organization list')).toBeInTheDocument()
    expect(within(table).getByText(/newPlan: TEAM/)).toBeInTheDocument()
    expect(table).not.toHaveTextContent('secret call notes')
  })
})
