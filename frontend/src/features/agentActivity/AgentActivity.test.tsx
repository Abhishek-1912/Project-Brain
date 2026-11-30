import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../../api/schema'
import { AppLayout } from '../../components/AppLayout'
import { CurrentOrgContext } from '../organizations/useOrganizations'
import { TaskListPage } from '../tasks/TaskListPage'
import { AgentActivityPage } from './AgentActivityPage'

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
const PROJECT = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
const TASK = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
const USER = 'dddddddd-dddd-4ddd-8ddd-dddddddddddd'
const BASE = `/organizations/${ORG}`

const row = (overrides = {}) => ({
  runId: 'run-1',
  agentId: 'agent-1',
  agentName: 'Backend agent',
  taskId: TASK,
  taskTitle: 'Book a table',
  projectId: PROJECT,
  projectName: 'Customer portal',
  status: 'RUNNING',
  currentStep: { step: 3, kind: 'TOOL', toolName: 'search_knowledge' },
  maxSteps: 20,
  costUsd: 0.0123,
  inputTokens: 100,
  outputTokens: 50,
  createdAt: '2026-11-29T10:00:00Z',
  startedAt: '2026-11-29T10:00:01Z',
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

const task = (projectId = PROJECT) => ({
  id: TASK,
  organizationId: ORG,
  projectId,
  title: 'Book a table',
  description: null,
  status: 'TODO',
  priority: 'MEDIUM',
  assigneeId: null,
  dueDate: null,
  responsibleJobRoleId: null,
  createdBy: USER,
  createdAt: '2026-11-20T10:00:00Z',
  updatedAt: '2026-11-21T10:00:00Z',
  version: 4,
})

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

const page = (items: unknown[]) => json(200, { items, page: 0, size: 100, totalItems: items.length })

type Handler = () => Response

function serve(routes: Record<string, Handler> = {}) {
  const calls: string[] = []
  const all: Record<string, Handler> = {
    [`GET ${BASE}/agent-activity`]: () => json(200, [row()]),
    [`GET ${BASE}/projects/${PROJECT}`]: () =>
      json(200, { id: PROJECT, organizationId: ORG, name: 'Customer portal', status: 'ACTIVE', version: 1 }),
    [`GET ${BASE}/projects/${PROJECT}/tasks`]: () => page([]),
    [`GET ${BASE}/members`]: () => page([]),
    [`GET ${BASE}/job-roles`]: () => page([]),
    [`GET ${BASE}/tasks/${TASK}`]: () => json(200, task()),
    ...routes,
  }
  vi.stubGlobal(
    'fetch',
    vi.fn(async (request: Request) => {
      const { pathname } = new URL(request.url)
      const key = `${request.method} ${pathname.replace('/api/v1', '')}`
      calls.push(key)
      const handler = all[key]
      return handler ? handler() : json(404, { title: 'Not Found', status: 404 })
    }),
  )
  return calls
}

const queryClient = () => new QueryClient({ defaultOptions: { queries: { retry: false } } })

function Where() {
  const { pathname, search } = useLocation()
  return <p data-testid="where">{pathname + search}</p>
}

function renderAt(path: string, role: Role = 'VIEWER') {
  render(
    <QueryClientProvider client={queryClient()}>
      <CurrentOrgContext.Provider value={organization(role)}>
        <MemoryRouter initialEntries={[path]}>
          <Routes>
            <Route path="/orgs/:orgId/agent-activity" element={<AgentActivityPage />} />
            <Route path="/orgs/:orgId/projects/:projectId" element={<TaskListPage />} />
          </Routes>
          <Where />
        </MemoryRouter>
      </CurrentOrgContext.Provider>
    </QueryClientProvider>,
  )
}

const activity = `/orgs/${ORG}/agent-activity`

describe('agent activity', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })

  it('shows which agent is on which task, its step and cost', async () => {
    serve()
    renderAt(activity)

    const link = await screen.findByRole('link', { name: 'Book a table' })
    expect(link).toHaveAttribute('href', `/orgs/${ORG}/projects/${PROJECT}?task=${TASK}`)
    for (const text of ['Backend agent', 'Customer portal', 'Step 3 of 20: search_knowledge', '$0.0123', 'Running']) {
      expect(screen.getByText(text)).toBeInTheDocument()
    }
  })

  it('says when a run is waiting to start or on a model step', async () => {
    serve({
      [`GET ${BASE}/agent-activity`]: () =>
        json(200, [
          row({ status: 'QUEUED', currentStep: null, startedAt: null }),
          row({ runId: 'run-2', currentStep: { step: 1, kind: 'MODEL', toolName: null }, status: 'NEEDS_INPUT' }),
        ]),
    })
    renderAt(activity)

    expect(await screen.findByText('Waiting to start', { selector: 'td' })).toBeInTheDocument()
    expect(screen.getByText('Step 1 of 20: model')).toBeInTheDocument()
    expect(screen.getByText('Needs input')).toBeInTheDocument()
  })

  it('says when nobody is working', async () => {
    serve({ [`GET ${BASE}/agent-activity`]: () => json(200, []) })
    renderAt(activity)

    expect(await screen.findByText('No agents are working right now.')).toBeInTheDocument()
  })

  it.each([
    ['RUNNING', 3],
    ['NEEDS_INPUT', 15],
  ])('asks again for %s after %i seconds', async (status, seconds) => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const calls = serve({ [`GET ${BASE}/agent-activity`]: () => json(200, [row({ status })]) })
    renderAt(activity)
    await screen.findByRole('link', { name: 'Book a table' })
    expect(calls).toHaveLength(1)

    await act(() => vi.advanceTimersByTimeAsync((seconds - 1) * 1000))
    expect(calls).toHaveLength(1)
    await act(() => vi.advanceTimersByTimeAsync(1500))
    expect(calls).toHaveLength(2)
  })

  it('gives every member the navigation link', async () => {
    serve({
      [`GET ${BASE}`]: () => json(200, organization('VIEWER')),
      [`GET ${BASE}/reviews/mine`]: () => page([]),
      'GET /organizations': () => page([organization('VIEWER')]),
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

    expect(await screen.findByRole('link', { name: 'Agent activity' })).toHaveAttribute('href', activity)
  })

  it('opens the linked task and forgets the link when closed', async () => {
    serve()
    renderAt(`/orgs/${ORG}/projects/${PROJECT}?task=${TASK}`, 'MEMBER')
    const user = userEvent.setup()

    expect(await screen.findByRole('dialog', { name: 'Edit task' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Cancel' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(screen.getByTestId('where')).toHaveTextContent(`/orgs/${ORG}/projects/${PROJECT}`)
    expect(screen.getByTestId('where').textContent).not.toContain('task=')
  })

  it.each([
    ['belongs to another project', () => json(200, task('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'))],
    ['does not exist', () => json(404, { title: 'Not Found', status: 404 })],
  ])('opens nothing when the linked task %s', async (_why, answer) => {
    const calls = serve({ [`GET ${BASE}/tasks/${TASK}`]: answer })
    renderAt(`/orgs/${ORG}/projects/${PROJECT}?task=${TASK}`, 'MEMBER')

    await screen.findByText('No tasks yet')
    await waitFor(() => expect(calls).toContain(`GET ${BASE}/tasks/${TASK}`))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})
