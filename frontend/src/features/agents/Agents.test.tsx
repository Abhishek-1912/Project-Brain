import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../../api/schema'
import { AppLayout } from '../../components/AppLayout'
import { CurrentOrgContext } from '../organizations/useOrganizations'
import { AgentsPage } from './AgentsPage'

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
const ROLE_ID = '33333333-3333-4333-8333-333333333333'
const API = `/organizations/${ORG}`

const TOOLS = [
  'list_projects',
  'search_knowledge',
  'get_architecture',
  'list_stories',
  'list_tasks',
  'list_job_roles',
  'list_notes',
]

const version = (overrides: Record<string, unknown> = {}) => ({
  id: crypto.randomUUID(),
  agentId: 'a-BACKEND',
  version: 1,
  rolePrompt: 'You are the Backend agent.',
  playbook: '1. Read the contract.',
  allowedTools: TOOLS,
  provider: 'groq',
  model: 'openai/gpt-oss-20b',
  maxTokensPerRun: 60000,
  maxCostUsdPerRun: 0.5,
  maxSteps: 20,
  outputKind: 'DRAFT_CODE',
  createdBy: ROLE_ID,
  createdAt: '2026-11-29T10:00:00Z',
  ...overrides,
})

const agent = (key: string, name: string, overrides: Record<string, unknown> = {}) => ({
  id: `a-${key}`,
  key,
  name,
  description: '',
  approverJobRoleId: ROLE_ID,
  isStandard: true,
  active: true,
  currentVersion: version({ agentId: `a-${key}` }),
  ...overrides,
})

const SIX = [
  agent('PROJECT_MANAGER', 'Project Manager agent'),
  agent('ARCHITECT', 'Architect agent'),
  agent('BACKEND', 'Backend agent'),
  agent('FRONTEND', 'Frontend agent'),
  agent('QA', 'QA agent'),
  agent('DEVOPS', 'DevOps agent'),
]

const MODELS = [
  {
    provider: 'groq',
    model: 'openai/gpt-oss-20b',
    displayName: 'GPT-OSS 20B',
    billingTier: 'FREE',
    inputUsdPerMillion: 0,
    outputUsdPerMillion: 0,
    tier: 'CHEAP',
  },
  {
    provider: 'groq',
    model: 'paid-model',
    displayName: 'Paid model',
    billingTier: 'PAID',
    inputUsdPerMillion: 0.75,
    outputUsdPerMillion: 3.75,
    tier: 'STRONG',
  },
]

const organization = (role: Role) => ({
  id: ORG,
  name: 'Acme Labs',
  slug: 'acme-labs',
  allowSelfApproval: true,
  role,
  createdBy: ROLE_ID,
  createdAt: '2026-11-20T10:00:00Z',
  updatedAt: '2026-11-20T10:00:00Z',
  version: 0,
})

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

type Handler = (request: Request) => Response | Promise<Response>

function serve(routes: Record<string, Handler> = {}) {
  const calls: { key: string; body: unknown }[] = []
  const all: Record<string, Handler> = {
    [`GET ${API}/agents`]: () => json(200, SIX),
    [`GET ${API}/ai-models`]: () => json(200, MODELS),
    [`GET ${API}/job-roles`]: () =>
      json(200, {
        items: [{ id: ROLE_ID, organizationId: ORG, name: 'Backend', active: true, version: 0 }],
        page: 0,
        size: 100,
        totalItems: 1,
        totalPages: 1,
      }),
    ...routes,
  }
  vi.stubGlobal(
    'fetch',
    vi.fn(async (request: Request) => {
      const { pathname } = new URL(request.url)
      const key = `${request.method} ${pathname.replace('/api/v1', '')}`
      const body = request.method === 'GET' ? undefined : await request.clone().json()
      calls.push({ key, body })
      const handler = all[key]
      return handler ? handler(request) : json(404, { title: 'Not Found', status: 404 })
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
          <AgentsPage />
        </MemoryRouter>
      </CurrentOrgContext.Provider>
    </QueryClientProvider>,
  )
}

const row = async (name: string) => (await screen.findByText(name)).closest('li')!

describe('agents', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('lists the agents with their job role, model and output', async () => {
    serve()
    renderPage()

    expect(await screen.findAllByRole('listitem')).toHaveLength(6)
    const backend = await row('Backend agent')
    expect(await within(backend).findByText(/Approved by Backend/)).toBeInTheDocument()
    expect(within(backend).getByText(/GPT-OSS 20B/)).toBeInTheDocument()
    expect(within(backend).getByText(/Draft code/)).toBeInTheDocument()
    expect(within(backend).getByText(/version 1/)).toBeInTheDocument()
  })

  it('shows a member no controls that change agents', async () => {
    serve()
    renderPage('MEMBER')

    const backend = await row('Backend agent')
    expect(screen.queryByRole('button', { name: 'New agent' })).not.toBeInTheDocument()
    expect(within(backend).queryByRole('button', { name: /Edit/ })).not.toBeInTheDocument()
    expect(within(backend).queryByRole('button', { name: /Deactivate/ })).not.toBeInTheDocument()
    expect(within(backend).getByRole('button', { name: 'History of Backend agent' })).toBeInTheDocument()
  })

  it.each([
    ['OWNER', true],
    ['ADMIN', true],
    ['MEMBER', false],
    ['VIEWER', false],
  ] as const)('shows %s the Agents link: %s', async (role, shown) => {
    serve({
      [`GET ${API}`]: () => json(200, organization(role)),
      [`GET ${API}/reviews/mine`]: () => json(200, { items: [], page: 0, size: 1, totalItems: 0, totalPages: 0 }),
      'GET /organizations': () => json(200, { items: [organization(role)] }),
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
    expect(screen.queryByRole('link', { name: 'Agents' }) !== null).toBe(shown)
  })

  it('saves a changed setup as a new version that appears in the history', async () => {
    const saved = version({ version: 2, rolePrompt: 'Write better code.' })
    const calls = serve({
      [`POST ${API}/agents/a-BACKEND/versions`]: () => json(201, saved),
      [`GET ${API}/agents/a-BACKEND/versions`]: () => json(200, [saved, version()]),
    })
    renderPage()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Edit Backend agent' }))
    const prompt = await screen.findByLabelText('Role prompt')
    await user.clear(prompt)
    await user.type(prompt, 'Write better code.')
    await user.click(screen.getByRole('button', { name: 'Save agent' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    const posted = calls.find((call) => call.key === `POST ${API}/agents/a-BACKEND/versions`)!
    expect(posted.body).toEqual({
      rolePrompt: 'Write better code.',
      playbook: '1. Read the contract.',
      allowedTools: TOOLS,
      provider: 'groq',
      model: 'openai/gpt-oss-20b',
      maxTokensPerRun: 60000,
      maxCostUsdPerRun: 0.5,
      maxSteps: 20,
      outputKind: 'DRAFT_CODE',
      outputKinds: ['DRAFT_CODE'],
    })
    // Name, description and role are unchanged, so the agent itself is not patched.
    expect(calls.some((call) => call.key.startsWith('PATCH'))).toBe(false)

    await user.click(screen.getByRole('button', { name: 'History of Backend agent' }))
    const history = await screen.findByRole('dialog')
    expect(await within(history).findByText('Version 2')).toBeInTheDocument()
    expect(within(history).getByText('Version 1')).toBeInTheDocument()
  })

  it('patches the agent without a new version when only its name changes', async () => {
    const calls = serve({
      [`PATCH ${API}/agents/a-BACKEND`]: () => json(200, agent('BACKEND', 'API agent')),
    })
    renderPage()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Edit Backend agent' }))
    const name = await screen.findByLabelText('Name')
    await user.clear(name)
    await user.type(name, 'API agent')
    await user.click(screen.getByRole('button', { name: 'Save agent' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(calls.find((call) => call.key.startsWith('PATCH'))!.body).toEqual({ name: 'API agent' })
    expect(calls.some((call) => call.key.startsWith('POST'))).toBe(false)
  })

  it('shows why the server refused a setup and keeps the form open', async () => {
    serve({
      [`POST ${API}/agents/a-BACKEND/versions`]: () =>
        json(422, {
          title: 'Unprocessable Entity',
          status: 422,
          detail: 'Validation failed.',
          errors: { maxSteps: ['must be less than or equal to 50'] },
        }),
    })
    renderPage()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Edit Backend agent' }))
    const steps = await screen.findByLabelText('Step limit')
    await user.clear(steps)
    await user.type(steps, '99')
    await user.click(screen.getByRole('button', { name: 'Save agent' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Validation failed.')
    expect(alert).toHaveTextContent('maxSteps: must be less than or equal to 50')
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it('lets an agent also produce pull requests', async () => {
    const calls = serve({
      [`POST ${API}/agents/a-BACKEND/versions`]: () => json(201, version({ version: 2 })),
    })
    renderPage()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Edit Backend agent' }))
    const kinds = await screen.findByRole('group', { name: 'Can also produce' })
    expect(within(kinds).getByRole('checkbox', { name: 'Draft code' })).toBeChecked()
    expect(within(kinds).getByRole('checkbox', { name: 'Draft code' })).toBeDisabled()
    await user.click(within(kinds).getByRole('checkbox', { name: 'Code change (pull request)' }))
    await user.click(screen.getByRole('button', { name: 'Save agent' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    const posted = calls.find((call) => call.key === `POST ${API}/agents/a-BACKEND/versions`)!.body as {
      outputKind: string
      outputKinds: string[]
    }
    expect(posted.outputKind).toBe('DRAFT_CODE')
    expect(posted.outputKinds).toEqual(['DRAFT_CODE', 'CODE_CHANGE'])
  })

  it('offers only the seven read tools and shows model prices', async () => {
    serve()
    renderPage()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Edit Backend agent' }))
    const tools = await screen.findByRole('group', { name: 'Allowed tools' })

    expect(within(tools).getAllByRole('checkbox').map((box) => box.getAttribute('value'))).toEqual(TOOLS)
    expect(screen.getByRole('option', { name: 'GPT-OSS 20B (free)' })).toBeInTheDocument()
    expect(
      screen.getByRole('option', { name: 'Paid model ($0.75 in, $3.75 out per million tokens)' }),
    ).toBeInTheDocument()
  })

  it('creates a custom agent with a key made from its name', async () => {
    const calls = serve({
      [`POST ${API}/agents`]: () => json(201, agent('CUSTOM_DOCS_WRITER', 'Docs writer', { isStandard: false })),
    })
    renderPage()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'New agent' }))
    await user.type(await screen.findByLabelText('Name'), 'Docs writer!')
    await user.selectOptions(screen.getByLabelText('Approver job role'), ROLE_ID)
    await user.type(screen.getByLabelText('Role prompt'), 'Write docs.')
    await user.click(screen.getByRole('button', { name: 'Save agent' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    const body = calls.find((call) => call.key === `POST ${API}/agents`)!.body as Record<string, unknown>
    expect(body.key).toBe('CUSTOM_DOCS_WRITER')
    expect(body.name).toBe('Docs writer!')
    expect(body.approverJobRoleId).toBe(ROLE_ID)
    expect(body.version).toMatchObject({ rolePrompt: 'Write docs.', outputKind: 'DOCUMENT', allowedTools: TOOLS })
  })

  it('asks for a name, job role and prompt before saving', async () => {
    const calls = serve()
    renderPage()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'New agent' }))
    await user.click(screen.getByRole('button', { name: 'Save agent' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Enter a name, a job role and a role prompt.')
    expect(calls.some((call) => call.key.startsWith('POST'))).toBe(false)
  })

  it('deactivates an agent', async () => {
    const calls = serve({
      [`PATCH ${API}/agents/a-BACKEND`]: () => json(200, agent('BACKEND', 'Backend agent', { active: false })),
    })
    renderPage()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Deactivate Backend agent' }))

    await waitFor(() =>
      expect(calls.find((call) => call.key.startsWith('PATCH'))?.body).toEqual({ active: false }),
    )
  })
})
