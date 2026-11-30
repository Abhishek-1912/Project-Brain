import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../../api/schema'
import { AgentActivityPage } from '../agentActivity/AgentActivityPage'
import { CurrentOrgContext } from '../organizations/useOrganizations'
import { TaskPanel } from '../tasks/TaskPanel'
import { UsagePage } from '../usage/UsagePage'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: {
      getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }),
    },
  },
}))

type Role = components['schemas']['Role']

const ORG = '11111111-1111-4111-8111-111111111111'
const PROJECT = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
const TASK = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
const ROLE_ID = '77777777-7777-4777-8777-777777777777'
const USER = 'dddddddd-dddd-4ddd-8ddd-dddddddddddd'
const BASE = `/organizations/${ORG}`
const TASK_PATH = `${BASE}/tasks/${TASK}`
const PR_URL = 'https://github.com/acme/shop/pull/5'

const task = (overrides = {}) => ({
  id: TASK,
  organizationId: ORG,
  projectId: PROJECT,
  title: 'Add login',
  description: null,
  status: 'IN_PROGRESS' as const,
  priority: 'MEDIUM' as const,
  assigneeId: null,
  dueDate: null,
  responsibleJobRoleId: ROLE_ID,
  createdBy: USER,
  createdAt: '2026-11-20T10:00:00Z',
  updatedAt: '2026-11-21T10:00:00Z',
  version: 4,
  ...overrides,
})

const contract = {
  id: 'c1',
  taskId: TASK,
  version: 1,
  goal: 'Let people sign in',
  acceptanceCriteria: ['A user can sign in'],
  inputs: { storyIds: [], architectureSections: [], noteIds: [], searches: [] },
  outputKind: 'CODE_CHANGE',
  checks: [],
  createdBy: USER,
  createdAt: '2026-11-29T10:00:00Z',
}

const step = (n: number, kind: string, summary: string, link: string | null = null) => ({
  step: n,
  kind,
  toolName: null,
  argumentSummary: null,
  inputTokens: 0,
  outputTokens: 0,
  durationMs: 10,
  outcome: 'OK',
  summary,
  link,
})

const run = (overrides = {}) => ({
  id: 'run-1',
  taskId: TASK,
  agentId: 'a1',
  agentName: 'Backend agent',
  agentVersion: 2,
  contractVersion: 1,
  status: 'RUNNING',
  errorCode: null,
  reason: null,
  provider: 'groq',
  model: 'cheap',
  inputTokens: 100,
  outputTokens: 50,
  costUsd: 0,
  stepsUsed: 2,
  steps: [
    step(1, 'FILE_WRITE', 'wrote src/Login.java'),
    step(2, 'COMMIT', 'committed a1b2c3d', 'https://github.com/acme/shop/commit/a1b2c3d'),
  ],
  submission: null,
  createdAt: '2026-11-29T10:00:00Z',
  finishedAt: null,
  ...overrides,
})

const codingSubmission = {
  outputKind: 'CODE_CHANGE',
  contractVersion: 1,
  content: {
    pullRequest: { number: 5, url: PR_URL },
    branch: 'pb/abc-login',
    headSha: 'abc1234',
    changedFiles: [{ path: 'src/Login.java', status: 'added', additions: 40, deletions: 0 }],
    checks: [{ name: 'test', command: './mvnw -q -B test', passed: 11, total: 12, failed: 1, outputTail: '1 failed' }],
    summary: 'Added a login page.',
    criteria: [{ criterion: 'A user can sign in', met: true, reason: 'LoginTest passes' }],
  },
  criteriaReport: [{ criterion: 'A user can sign in', met: true, reason: 'LoginTest passes' }],
  checkResults: [],
}

const pullRequest = (overrides = {}) => ({
  id: 'p1',
  number: 5,
  url: PR_URL,
  state: 'OPEN',
  branch: 'pb/abc-login',
  headSha: 'abc1234',
  approvedSha: null,
  ...overrides,
})

const queued = () =>
  page([{ task: task({ status: 'IN_REVIEW' }), projectName: 'Shop', jobRoleName: 'Backend', submittedBy: USER,
    submittedByName: 'Pat', submittedAt: '2026-11-29T10:00:00Z', approvalBasis: 'OWNER_FALLBACK', selfApproval: false }])

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

const page = (items: unknown[]) => json(200, { items, page: 0, size: 100, totalItems: items.length })

type Handler = () => Response

function serve(routes: Record<string, Handler> = {}) {
  const calls: { key: string; body: unknown }[] = []
  const all: Record<string, Handler> = {
    [`GET ${TASK_PATH}/contract`]: () => json(200, contract),
    [`GET ${TASK_PATH}/agent-runs`]: () => json(200, [run()]),
    [`GET ${BASE}/agent-runs/run-1`]: () => json(200, run()),
    [`GET ${TASK_PATH}/pull-request`]: () => json(200, pullRequest()),
    [`GET ${TASK_PATH}/reviews`]: () => page([]),
    [`GET ${BASE}/reviews/mine`]: () => page([]),
    [`GET ${BASE}/job-roles`]: () => page([{ id: ROLE_ID, organizationId: ORG, name: 'Backend', active: true }]),
    [`GET ${BASE}/agents`]: () => json(200, []),
    [`GET ${BASE}/projects/${PROJECT}/knowledge/notes`]: () => json(200, { items: [] }),
    [`GET ${TASK_PATH}`]: () => json(200, task()),
    ...routes,
  }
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

const org = (role: Role) => ({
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

function renderWith(role: Role, element: React.ReactNode) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <CurrentOrgContext.Provider value={org(role)}>
        <MemoryRouter>{element}</MemoryRouter>
      </CurrentOrgContext.Provider>
    </QueryClientProvider>,
  )
}

const renderPanel = (role: Role = 'MEMBER', overrides = {}, readOnly = false) =>
  renderWith(role, <TaskPanel orgId={ORG} projectId={PROJECT} task={task(overrides)} members={[]}
    readOnly={readOnly} onClose={() => {}} />)

describe('coding work on a task', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('shows the draft pull request and each step with its link while the agent works', async () => {
    serve()
    renderPanel()

    const card = await screen.findByRole('region', { name: 'Pull request' })
    expect(within(card).getByText('Draft')).toBeInTheDocument()
    expect(within(card).getByRole('link', { name: 'Pull request #5' })).toHaveAttribute('href', PR_URL)
    expect(await screen.findByText('wrote src/Login.java')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'committed a1b2c3d' })).toHaveAttribute(
      'href',
      'https://github.com/acme/shop/commit/a1b2c3d',
    )
  })

  it('stops a running coding agent, but not for a viewer', async () => {
    const calls = serve({ [`POST ${BASE}/agent-runs/run-1/stop`]: () => new Response(null, { status: 204 }) })
    renderPanel()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Stop agent' }))

    await waitFor(() => expect(calls.some((call) => call.key === `POST ${BASE}/agent-runs/run-1/stop`)).toBe(true))
  })

  it('hides Stop from a viewer', async () => {
    serve()
    renderPanel('VIEWER', {}, true)

    expect(await screen.findByText('wrote src/Login.java')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Stop agent' })).not.toBeInTheDocument()
  })

  it('shows failed tests first, the changed files and a link to review on GitHub', async () => {
    const done = run({ status: 'SUCCEEDED', submission: codingSubmission })
    serve({
      [`GET ${TASK_PATH}/agent-runs`]: () => json(200, [done]),
      [`GET ${BASE}/agent-runs/run-1`]: () => json(200, done),
    })
    renderPanel('MEMBER', { status: 'IN_REVIEW' })

    const work = await screen.findByRole('region', { name: 'Submitted work' })
    const warning = within(work).getByText('test: 11 passed, 1 failed')
    expect(warning).toBeInTheDocument()
    expect(within(work).getByText('src/Login.java')).toBeInTheDocument()
    expect(within(work).getByText('+40 −0')).toBeInTheDocument()
    expect(within(work).getByRole('link', { name: 'Review on GitHub' })).toHaveAttribute('href', PR_URL)
    expect(within(work).queryByRole('button', { name: 'Download as ZIP' })).not.toBeInTheDocument()
  })

  it('approves at the commit shown and explains when the pull request moved on', async () => {
    const done = run({ status: 'SUCCEEDED', submission: codingSubmission })
    const calls = serve({
      [`GET ${TASK_PATH}/agent-runs`]: () => json(200, [done]),
      [`GET ${BASE}/agent-runs/run-1`]: () => json(200, done),
      [`GET ${BASE}/reviews/mine`]: queued,
      [`POST ${TASK_PATH}/approve`]: () =>
        json(409, { title: 'Conflict', status: 409,
          detail: 'The pull request changed. Look at the new commits and approve again.' }),
    })
    renderPanel('OWNER', { status: 'IN_REVIEW' })
    const user = userEvent.setup()

    await screen.findByRole('region', { name: 'Pull request' })
    await user.click(await screen.findByRole('button', { name: 'Approve' }))

    expect(await screen.findByText('The pull request changed. Look at the new commits and approve again.'))
      .toBeInTheDocument()
    expect(calls.find((call) => call.key === `POST ${TASK_PATH}/approve`)!.body).toMatchObject({ headSha: 'abc1234' })
  })

  it('tells the reviewer when a rejection could not reach GitHub', async () => {
    const done = run({ status: 'SUCCEEDED', submission: codingSubmission })
    serve({
      [`GET ${TASK_PATH}/agent-runs`]: () => json(200, [done]),
      [`GET ${BASE}/agent-runs/run-1`]: () => json(200, done),
      [`GET ${BASE}/reviews/mine`]: queued,
      [`POST ${TASK_PATH}/reject`]: () =>
        json(200, { ...task({ status: 'IN_PROGRESS', version: 5 }),
          githubWarning: 'Rejected, but the comment could not be posted on GitHub. Add it there by hand.' }),
    })
    renderPanel('OWNER', { status: 'IN_REVIEW' })
    const user = userEvent.setup()

    await user.type(await screen.findByLabelText(/comment/i), 'Add a test.')
    await user.click(screen.getByRole('button', { name: 'Reject' }))

    expect(await screen.findByText('Rejected, but the comment could not be posted on GitHub. Add it there by hand.'))
      .toBeInTheDocument()
  })

  it('shows a merged pull request as merged', async () => {
    serve({
      [`GET ${TASK_PATH}/agent-runs`]: () => json(200, [run({ status: 'SUCCEEDED' })]),
      [`GET ${BASE}/agent-runs/run-1`]: () => json(200, run({ status: 'SUCCEEDED' })),
      [`GET ${TASK_PATH}/pull-request`]: () => json(200, pullRequest({ state: 'MERGED' })),
    })
    renderPanel('MEMBER', { status: 'DONE' })

    const card = await screen.findByRole('region', { name: 'Pull request' })
    expect(await within(card).findByText('Merged')).toBeInTheDocument()
  })

  it('shows the Jira ticket, its last problem, and retries', async () => {
    const calls = serve({
      [`GET ${TASK_PATH}/jira`]: () =>
        json(200, { key: 'SHOP-1', url: 'https://acme.atlassian.net/browse/SHOP-1', lastError: 'Jira did not answer. Try again.',
          prLinked: false, doneSynced: false }),
      [`POST ${TASK_PATH}/jira/retry`]: () =>
        json(200, { key: 'SHOP-1', url: 'https://acme.atlassian.net/browse/SHOP-1', prLinked: true, doneSynced: false }),
    })
    renderPanel()
    const user = userEvent.setup()

    expect(await screen.findByRole('link', { name: 'SHOP-1' })).toHaveAttribute(
      'href',
      'https://acme.atlassian.net/browse/SHOP-1',
    )
    expect(screen.getByText('Jira did not answer. Try again.')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Retry Jira' }))

    await waitFor(() => expect(screen.queryByText('Jira did not answer. Try again.')).not.toBeInTheDocument())
    expect(calls.some((call) => call.key === `POST ${TASK_PATH}/jira/retry`)).toBe(true)
  })

  it('shows each coding run’s latest step and pull request on Agent activity', async () => {
    serve({
      [`GET ${BASE}/agent-activity`]: () =>
        json(200, [{
          runId: 'run-1', agentId: 'a1', agentName: 'Backend agent', taskId: TASK, taskTitle: 'Add login',
          projectId: PROJECT, projectName: 'Shop', status: 'RUNNING',
          currentStep: { step: 3, kind: 'FILE_WRITE', toolName: null, summary: 'wrote src/Login.java' },
          maxSteps: 40, costUsd: 0, inputTokens: 0, outputTokens: 0, createdAt: '2026-11-29T10:00:00Z',
          startedAt: '2026-11-29T10:00:00Z', pullRequestUrl: PR_URL,
        }]),
    })
    renderWith('VIEWER', <AgentActivityPage />)

    expect(await screen.findByText('Step 3 of 40: wrote src/Login.java')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Pull request' })).toHaveAttribute('href', PR_URL)
  })

  it('shows how long each worker ran on the Usage page', async () => {
    serve({
      [`GET ${BASE}/usage`]: () =>
        json(200, {
          month: { costUsd: 0, tokens: 0 },
          budget: { monthlyLimitUsd: 5, monthlyTokenLimit: 2_000_000, warnPercent: 80 },
          warning: false, blocked: false, byProject: [], byAgent: [],
          recentRuns: [{ runId: 'r1', runType: 'AGENT', projectId: PROJECT, taskId: TASK, agentName: 'Backend agent',
            provider: 'groq', model: 'cheap', inputTokens: 1, outputTokens: 1, costUsd: 0, status: 'SUCCEEDED',
            createdAt: '2026-11-29T10:00:00Z', workerSeconds: 340 }],
        }),
    })
    renderWith('OWNER', <UsagePage />)

    expect(await screen.findByText('5 min 40 s')).toBeInTheDocument()
  })
})
