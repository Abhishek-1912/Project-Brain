import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../../api/schema'
import { AppLayout } from '../../components/AppLayout'
import { CurrentOrgContext } from '../organizations/useOrganizations'
import { UsagePage } from './UsagePage'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: {
      getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }),
    },
  },
}))

vi.mock('../../auth/AuthProvider', () => ({
  useAuth: () => ({ user: { email: 'person@example.test' }, signOut: async () => {} }),
}))

type Role = components['schemas']['Role']

const ORG = '11111111-1111-4111-8111-111111111111'
const USER = 'dddddddd-dddd-4ddd-8ddd-dddddddddddd'
const BASE = `/organizations/${ORG}`

const report = (overrides = {}) => ({
  month: { costUsd: 1.25, tokens: 400_000 },
  budget: { monthlyLimitUsd: 5, monthlyTokenLimit: 2_000_000, warnPercent: 80 },
  warning: false,
  blocked: false,
  byProject: [
    {
      projectId: 'p1',
      name: 'Customer portal',
      monthCostUsd: 1.25,
      monthTokens: 400_000,
      totalCostUsd: 3.5,
      totalTokens: 900_000,
    },
  ],
  byAgent: [
    { agentId: 'a1', name: 'Backend agent', monthCostUsd: 0.75, monthTokens: 1500, totalCostUsd: 0.75, totalTokens: 1500 },
  ],
  recentRuns: [
    {
      runId: 'r1',
      runType: 'AGENT',
      projectId: 'p1',
      taskId: 't1',
      agentName: 'Backend agent',
      provider: 'groq',
      model: 'openai/gpt-oss-20b',
      inputTokens: 1000,
      outputTokens: 500,
      costUsd: 0.002,
      status: 'SUCCEEDED',
      createdAt: '2026-11-29T10:00:00Z',
    },
    {
      runId: 'r2',
      runType: 'CONTRACT_DRAFT',
      projectId: 'p1',
      taskId: null,
      agentName: null,
      provider: null,
      model: null,
      inputTokens: 0,
      outputTokens: 0,
      costUsd: 0,
      status: 'FAILED',
      createdAt: '2026-11-29T09:00:00Z',
    },
  ],
  ...overrides,
})

const organization = (role: Role) => ({
  id: ORG,
  name: 'Acme Labs',
  slug: 'acme-labs',
  allowSelfApproval: true,
  role,
  createdBy: USER,
  createdAt: '2026-11-20T10:00:00Z',
  updatedAt: '2026-11-20T10:00:00Z',
  version: 0,
})

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

type Handler = () => Response

function serve(routes: Record<string, Handler> = {}) {
  const calls: { key: string; body: unknown }[] = []
  const all: Record<string, Handler> = { [`GET ${BASE}/usage`]: () => json(200, report()), ...routes }
  vi.stubGlobal(
    'fetch',
    vi.fn(async (request: Request) => {
      const { pathname } = new URL(request.url)
      const key = `${request.method} ${pathname.replace('/api/v1', '')}`
      const text = await request.clone().text()
      calls.push({ key, body: text ? JSON.parse(text) : undefined })
      const handler = all[key]
      return handler ? handler() : json(404, { title: 'Not Found', status: 404 })
    }),
  )
  return calls
}

const queryClient = () => new QueryClient({ defaultOptions: { queries: { retry: false } } })

function renderPage(role: Role = 'OWNER') {
  render(
    <QueryClientProvider client={queryClient()}>
      <CurrentOrgContext.Provider value={organization(role)}>
        <MemoryRouter>
          <UsagePage />
        </MemoryRouter>
      </CurrentOrgContext.Provider>
    </QueryClientProvider>,
  )
}

describe('usage', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('shows an admin the spending but no budget form', async () => {
    serve()
    renderPage('ADMIN')

    expect(await screen.findByText('$1.25 of $5.00')).toBeInTheDocument()
    expect(screen.getByText('400,000 of 2,000,000 tokens')).toBeInTheDocument()
    const projects = screen.getByRole('table', { name: 'By project' })
    expect(within(projects).getByText('Customer portal')).toBeInTheDocument()
    expect(within(projects).getByText('900,000')).toBeInTheDocument()
    expect(within(screen.getByRole('table', { name: 'By agent' })).getByText('Backend agent')).toBeInTheDocument()
    const recent = screen.getByRole('table', { name: 'Recent runs' })
    expect(within(recent).getByText('openai/gpt-oss-20b')).toBeInTheDocument()
    expect(within(recent).getByText('Contract draft')).toBeInTheDocument()
    expect(within(recent).getByText('1,500')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save budget' })).not.toBeInTheDocument()
    expect(screen.queryByRole('status')).not.toBeInTheDocument()
  })

  it('lets the owner change the budget', async () => {
    const calls = serve({
      [`PUT ${BASE}/budget`]: () =>
        json(200, { monthlyLimitUsd: 10, monthlyTokenLimit: 500_000, warnPercent: 70 }),
    })
    renderPage()
    const user = userEvent.setup()

    const dollars = await screen.findByLabelText('Monthly limit (US dollars)')
    expect(dollars).toHaveValue(5)
    await user.clear(dollars)
    await user.type(dollars, '10')
    const tokens = screen.getByLabelText('Monthly token limit')
    await user.clear(tokens)
    await user.type(tokens, '500000')
    const warn = screen.getByLabelText('Warn at (percent)')
    await user.clear(warn)
    await user.type(warn, '70')
    await user.click(screen.getByRole('button', { name: 'Save budget' }))

    expect(await screen.findByText('Budget saved.')).toBeInTheDocument()
    expect(calls.find((call) => call.key.startsWith('PUT'))!.body).toEqual({
      monthlyLimitUsd: 10,
      monthlyTokenLimit: 500_000,
      warnPercent: 70,
    })
    await waitFor(() => expect(calls.filter((call) => call.key === `GET ${BASE}/usage`)).toHaveLength(2))
  })

  it('does not send an empty budget, and shows why the server refused one', async () => {
    const calls = serve({
      [`PUT ${BASE}/budget`]: () =>
        json(422, {
          title: 'Unprocessable Entity',
          status: 422,
          detail: 'Validation failed.',
          errors: { warnPercent: ['must be less than or equal to 100'] },
        }),
    })
    renderPage()
    const user = userEvent.setup()

    const warn = await screen.findByLabelText('Warn at (percent)')
    await user.clear(warn)
    await user.click(screen.getByRole('button', { name: 'Save budget' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Fill in all three numbers.')
    expect(calls.some((call) => call.key.startsWith('PUT'))).toBe(false)

    await user.type(warn, '101')
    await user.click(screen.getByRole('button', { name: 'Save budget' }))
    expect(await screen.findByText(/must be less than or equal to 100/)).toBeInTheDocument()
  })

  it.each([
    [true, false, 'This month’s AI spending has reached 80% of the budget.'],
    [true, true, 'The monthly AI budget is used up. New AI work is refused until the Owner raises it.'],
  ])('warns when warning is %s and blocked is %s', async (warning, blocked, text) => {
    serve({ [`GET ${BASE}/usage`]: () => json(200, report({ warning, blocked })) })
    renderPage('ADMIN')

    // The loading state is a status too, so the banner is found by its words.
    expect(await screen.findByText(text)).toHaveAttribute('role', 'status')
  })

  it.each([
    ['OWNER', true],
    ['ADMIN', true],
    ['MEMBER', false],
    ['VIEWER', false],
  ] as const)('shows %s the Usage link: %s', async (role, shown) => {
    serve({
      [`GET ${BASE}`]: () => json(200, organization(role)),
      [`GET ${BASE}/reviews/mine`]: () => json(200, { items: [], page: 0, size: 1, totalItems: 0 }),
      'GET /organizations': () => json(200, { items: [organization(role)], page: 0, size: 100, totalItems: 1 }),
    })
    render(
      <QueryClientProvider client={queryClient()}>
        <MemoryRouter initialEntries={[`/orgs/${ORG}`]}>
          <Routes>
            <Route path="/orgs/:orgId" element={<AppLayout />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    await screen.findByRole('link', { name: 'Access tokens' })
    expect(screen.queryByRole('link', { name: 'Usage' }) !== null).toBe(shown)
  })
})
