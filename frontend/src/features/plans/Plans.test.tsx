import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AppLayout } from '../../components/AppLayout'
import { CreateOrganizationPage } from '../organizations/CreateOrganizationPage'
import { ProjectFormDialog } from '../projects/ProjectFormDialog'
import { ASHA, BASE, json, ORG, renderAt, serve } from '../quality/testSupport'
import { PlanBanner } from './PlanBanner'
import { PlanUsagePage } from './PlanUsagePage'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

vi.mock('../../auth/AuthProvider', () => ({
  useAuth: () => ({ user: { email: 'person@example.test' }, signOut: async () => {} }),
}))

const DAY = 24 * 60 * 60 * 1000

const subscription = (overrides: Record<string, unknown> = {}) => ({
  planKey: 'STARTER', planName: 'Starter', status: 'TRIAL', effectiveStatus: 'TRIAL',
  trialEndsAt: new Date(Date.now() + 20 * DAY).toISOString(), readOnly: false,
  limits: [
    { limit: 'members', label: 'Members', max: 3, used: 2 },
    { limit: 'projects', label: 'Projects', max: null, used: 5 },
    { limit: 'aiMonthlyUsd', label: 'AI budget per month (US dollars)', max: '5.00', used: null },
  ],
  ...overrides,
})

const serveSubscription = (body: unknown) => serve({ [`GET ${BASE}/subscription`]: () => json(200, body) })

describe('plan banner', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('shows the days left when the trial ends within 7 days', async () => {
    serveSubscription(subscription({ trialEndsAt: new Date(Date.now() + 3 * DAY - 60_000).toISOString() }))
    renderAt(<PlanBanner orgId={ORG} />, '/')
    expect(await screen.findByText('Trial ends in 3 days')).toBeInTheDocument()
  })

  it('shows nothing when the trial ends later than 7 days from now', async () => {
    const calls = serveSubscription(subscription())
    renderAt(<PlanBanner orgId={ORG} />, '/')
    await vi.waitFor(() => expect(calls.some((call) => call.key === `GET ${BASE}/subscription`)).toBe(true))
    await new Promise((resolve) => setTimeout(resolve, 20))
    expect(screen.queryByRole('status')).not.toBeInTheDocument()
  })

  it('shows the read-only text when the organization is read-only', async () => {
    serveSubscription(subscription({ effectiveStatus: 'TRIAL_ENDED', readOnly: true,
      trialEndsAt: new Date(Date.now() - DAY).toISOString() }))
    renderAt(<PlanBanner orgId={ORG} />, '/')
    expect(await screen.findByText('This organization is read-only. Ask the platform owner.')).toBeInTheDocument()
  })
})

describe('plan and usage page', () => {
  afterEach(() => vi.unstubAllGlobals())

  const renderPage = (role: 'OWNER' | 'ADMIN' | 'MEMBER' = 'OWNER') =>
    renderAt(
      <Routes>
        <Route path="/orgs/:orgId/plan" element={<PlanUsagePage />} />
      </Routes>,
      `/orgs/${ORG}/plan`,
      role,
    )

  it('shows the plan, each limit as used of max with a bar, and Unlimited', async () => {
    serveSubscription(subscription())
    renderPage()
    expect(await screen.findByText('Starter')).toBeInTheDocument()
    expect(screen.getByText('2 of 3')).toBeInTheDocument()
    expect(screen.getByRole('progressbar', { name: 'Members used' })).toHaveAttribute('value', '2')
    expect(screen.getByText('5 used, Unlimited')).toBeInTheDocument()
    expect(screen.getByText('Up to $5.00')).toBeInTheDocument()
  })

  it('tells a Member the page is for Owners and Admins', () => {
    serveSubscription(subscription())
    renderPage('MEMBER')
    expect(screen.getByText('The plan is for Owners and Admins')).toBeInTheDocument()
  })
})

describe('server messages', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('shows the plan limit message when creating a project', async () => {
    const detail = 'Your plan allows 3 projects. Ask the platform owner to change your plan.'
    serve({
      [`POST ${BASE}/projects`]: () =>
        json(409, { title: 'Conflict', status: 409, detail, code: 'PLAN_LIMIT_REACHED', limit: 'projects', used: 3 }),
    })
    renderAt(<ProjectFormDialog orgId={ORG} onClose={() => {}} />, '/')
    await userEvent.type(screen.getByLabelText('Project name'), 'Fourth')
    await userEvent.click(screen.getByRole('button', { name: 'Create project' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(detail)
  })

  it('shows the read-only message when creating a project', async () => {
    const detail = 'This organization’s plan is not active. You can view your data but not change it. Ask the platform owner.'
    serve({
      [`POST ${BASE}/projects`]: () =>
        json(403, { title: 'Forbidden', status: 403, detail, code: 'ORGANIZATION_READ_ONLY' }),
    })
    renderAt(<ProjectFormDialog orgId={ORG} onClose={() => {}} />, '/')
    await userEvent.type(screen.getByLabelText('Project name'), 'Fourth')
    await userEvent.click(screen.getByRole('button', { name: 'Create project' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(detail)
  })

  it('shows the trial limit message on the create organization page', async () => {
    serve({
      'GET /organizations': () => json(200, { items: [], page: 0, size: 100, totalItems: 0 }),
      'POST /organizations': () =>
        json(409, { title: 'Conflict', status: 409, detail: 'You already have a trial organization.', code: 'TRIAL_LIMIT' }),
    })
    renderAt(<CreateOrganizationPage />, '/orgs/new')
    await userEvent.type(screen.getByLabelText('Organization name'), 'Second Labs')
    await userEvent.click(screen.getByRole('button', { name: 'Create organization' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('You already have a trial organization.')
  })

  it('shows the closed message on the create organization page', async () => {
    serve({
      'GET /organizations': () => json(200, { items: [], page: 0, size: 100, totalItems: 0 }),
      'POST /organizations': () =>
        json(403, { title: 'Forbidden', status: 403, detail: 'New organizations are not open right now.', code: 'ORGANIZATIONS_CLOSED' }),
    })
    renderAt(<CreateOrganizationPage />, '/orgs/new')
    await userEvent.type(screen.getByLabelText('Organization name'), 'Second Labs')
    await userEvent.click(screen.getByRole('button', { name: 'Create organization' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('New organizations are not open right now.')
  })
})

describe('the Plan link and the banner in the layout', () => {
  afterEach(() => vi.unstubAllGlobals())

  it.each([
    ['OWNER', true],
    ['ADMIN', true],
    ['MEMBER', false],
  ] as const)('shows %s the Plan link: %s', async (role, shown) => {
    const organization = {
      id: ORG, name: 'Acme Labs', slug: 'acme-labs', allowSelfApproval: true, role, createdBy: ASHA,
      createdAt: '2026-11-20T10:00:00Z', updatedAt: '2026-11-20T10:00:00Z', version: 0,
    }
    serve({
      [`GET ${BASE}`]: () => json(200, organization),
      [`GET ${BASE}/reviews/mine`]: () => json(200, { items: [], page: 0, size: 1, totalItems: 0 }),
      [`GET ${BASE}/subscription`]: () => json(200, subscription({ readOnly: true, effectiveStatus: 'SUSPENDED' })),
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
    expect(screen.queryByRole('link', { name: 'Plan' }) !== null).toBe(shown)
    expect(await screen.findByText('This organization is read-only. Ask the platform owner.')).toBeInTheDocument()
  })
})
