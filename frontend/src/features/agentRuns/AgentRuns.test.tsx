import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../../api/schema'
import { CurrentOrgContext } from '../organizations/useOrganizations'
import { TaskPanel } from '../tasks/TaskPanel'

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

const task = (overrides = {}) => ({
  id: TASK,
  organizationId: ORG,
  projectId: PROJECT,
  title: 'Book a table',
  description: null,
  status: 'TODO' as const,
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

const contract = (overrides = {}) => ({
  id: crypto.randomUUID(),
  taskId: TASK,
  version: 1,
  goal: 'Let guests book',
  acceptanceCriteria: ['A booking is saved'],
  inputs: { storyIds: [], architectureSections: [], noteIds: [], searches: [] },
  outputKind: 'DRAFT_CODE',
  checks: ['CRITERIA_ANSWERED'],
  createdBy: USER,
  createdAt: '2026-11-29T10:00:00Z',
  ...overrides,
})

const agent = (id: string, name: string, isStandard: boolean, overrides = {}) => ({
  id,
  key: isStandard ? 'BACKEND' : 'CUSTOM_API',
  name,
  description: '',
  approverJobRoleId: ROLE_ID,
  isStandard,
  active: true,
  currentVersion: {
    id: crypto.randomUUID(),
    agentId: id,
    version: 1,
    rolePrompt: 'Prompt',
    playbook: '',
    allowedTools: [],
    provider: 'groq',
    model: 'openai/gpt-oss-20b',
    maxTokensPerRun: 60000,
    maxCostUsdPerRun: 0.5,
    maxSteps: 20,
    outputKind: 'DRAFT_CODE',
    createdBy: USER,
    createdAt: '2026-11-29T10:00:00Z',
  },
  ...overrides,
})

const run = (overrides = {}) => ({
  id: 'run-1',
  taskId: TASK,
  agentId: 'standard',
  agentName: 'Backend agent',
  agentVersion: 1,
  contractVersion: 1,
  status: 'SUCCEEDED',
  errorCode: null,
  reason: null,
  provider: 'groq',
  model: 'openai/gpt-oss-20b',
  inputTokens: 1000,
  outputTokens: 500,
  costUsd: 0.002,
  stepsUsed: 1,
  steps: [],
  submission: null,
  createdAt: '2026-11-29T10:00:00Z',
  finishedAt: null,
  ...overrides,
})

const submission = {
  outputKind: 'DRAFT_CODE',
  contractVersion: 1,
  content: {
    summary: 'Booking drafted',
    plan: ['Add a booking route'],
    sections: [],
    testCases: [],
    tasks: [],
    files: [{ path: 'src/Booking.java', language: 'java', content: 'class Booking {}' }],
  },
  criteriaReport: [{ criterion: 'A booking is saved', met: false, reason: 'No database yet' }],
  checkResults: [
    { name: 'SCHEMA_VALID', passed: true, message: 'The submission has the right shape.' },
    { name: 'SAFE_PATHS', passed: false, message: 'A file path leaves the project.' },
  ],
}

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

const page = (items: unknown[]) => json(200, { items, page: 0, size: 100, totalItems: items.length })

type Handler = () => Response

function serve(routes: Record<string, Handler> = {}) {
  const calls: { key: string; body: unknown }[] = []
  const all: Record<string, Handler> = {
    [`GET ${TASK_PATH}/contract`]: () => json(200, contract()),
    [`GET ${TASK_PATH}/agent-runs`]: () => json(200, []),
    [`GET ${TASK_PATH}/reviews`]: () => page([]),
    [`GET ${BASE}/reviews/mine`]: () => page([]),
    [`GET ${BASE}/job-roles`]: () => page([{ id: ROLE_ID, organizationId: ORG, name: 'Backend', active: true }]),
    [`GET ${BASE}/agents`]: () =>
      json(200, [agent('custom', 'API agent', false), agent('standard', 'Backend agent', true)]),
    [`GET ${BASE}/projects/${PROJECT}/knowledge/notes`]: () => json(200, { items: [] }),
    [`GET ${TASK_PATH}`]: () => json(200, task({ status: 'IN_PROGRESS', version: 5 })),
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

const missing = () => json(404, { title: 'Not Found', status: 404, detail: 'This task has no contract yet.' })

function renderPanel(role: Role = 'MEMBER', readOnly = false, overrides = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const org = {
    id: ORG,
    name: 'Acme Labs',
    slug: 'acme-labs',
    allowSelfApproval: true,
    role,
    createdBy: USER,
    createdAt: '2026-11-20T10:00:00Z',
    updatedAt: '2026-11-20T10:00:00Z',
    version: 0,
  }
  render(
    <QueryClientProvider client={client}>
      <CurrentOrgContext.Provider value={org}>
        <MemoryRouter>
          <TaskPanel
            orgId={ORG}
            projectId={PROJECT}
            task={task(overrides)}
            members={[]}
            readOnly={readOnly}
            onClose={() => {}}
          />
        </MemoryRouter>
      </CurrentOrgContext.Provider>
    </QueryClientProvider>,
  )
}

const agentArea = () => screen.findByRole('region', { name: 'Agent' })

describe('agent runs on a task', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })

  it('asks for a contract before an agent can run', async () => {
    serve({ [`GET ${TASK_PATH}/contract`]: missing })
    renderPanel()

    expect(await screen.findByText(/Add a contract first/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Run agent' })).not.toBeInTheDocument()
  })

  it('fills the editor with a draft and saves only what the person confirms', async () => {
    const calls = serve({
      [`GET ${TASK_PATH}/contract`]: missing,
      [`POST ${TASK_PATH}/contract/draft`]: () =>
        json(200, {
          goal: 'Drafted goal',
          acceptanceCriteria: ['First', 'Second'],
          inputs: { storyIds: [], architectureSections: ['overview'], noteIds: [], searches: ['booking rules'] },
          outputKind: 'DRAFT_CODE',
        }),
      [`PUT ${TASK_PATH}/contract`]: () => json(201, contract({ goal: 'My goal' })),
    })
    renderPanel()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Draft contract' }))
    const goal = await screen.findByLabelText('Goal')
    expect(goal).toHaveValue('Drafted goal')
    expect(screen.getByLabelText('Acceptance criteria, one per line')).toHaveValue('First\nSecond')
    expect(calls.some((call) => call.key.startsWith('PUT'))).toBe(false)

    await user.clear(goal)
    await user.type(goal, 'My goal')
    await user.click(screen.getByRole('button', { name: 'Save contract' }))

    await waitFor(() => expect(screen.queryByLabelText('Goal')).not.toBeInTheDocument())
    expect(calls.find((call) => call.key.startsWith('PUT'))!.body).toEqual({
      goal: 'My goal',
      acceptanceCriteria: ['First', 'Second'],
      inputs: { storyIds: [], architectureSections: ['overview'], noteIds: [], searches: ['booking rules'] },
      outputKind: 'DRAFT_CODE',
    })
  })

  it('offers Code change only when the project has a linked repository', async () => {
    serve()
    renderPanel()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Edit contract' }))
    expect(await screen.findByRole('option', { name: 'Code change (pull request)' })).toBeDisabled()
    expect(screen.getByText('Link a GitHub repository to this project to choose Code change.')).toBeInTheDocument()
  })

  it('allows Code change with a linked repository', async () => {
    serve({
      [`GET ${BASE}/projects/${PROJECT}/repository`]: () =>
        json(200, { configured: true, linked: true, owner: 'acme', name: 'shop', defaultBranch: 'main' }),
    })
    renderPanel()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Edit contract' }))
    await waitFor(() =>
      expect(screen.getByRole('option', { name: 'Code change (pull request)' })).not.toBeDisabled(),
    )
  })

  it('offers the standard agent first and starts the chosen run', async () => {
    const calls = serve({
      [`POST ${TASK_PATH}/agent-runs`]: () => json(202, run({ status: 'QUEUED' })),
    })
    renderPanel()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Run agent' }))
    const dialog = await screen.findByRole('dialog', { name: 'Run agent' })
    expect(await within(dialog).findByLabelText('Agent')).toHaveValue('standard')
    expect(within(dialog).getByText(/60,000 tokens and \$0.50/)).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: 'Start run' }))

    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Run agent' })).not.toBeInTheDocument())
    expect(calls.find((call) => call.key === `POST ${TASK_PATH}/agent-runs`)!.body).toEqual({ agentId: 'standard' })
  })

  it.each([
    [true, true, 'The monthly AI budget is used up.', true],
    [true, false, 'The monthly AI budget is nearly used up.', false],
  ])('warns an owner about the budget (warning %s, blocked %s)', async (warning, blocked, text, disabled) => {
    serve({ [`GET ${BASE}/usage`]: () => json(200, { warning, blocked }) })
    renderPanel('OWNER')
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Run agent' }))

    expect(await screen.findByText(new RegExp(text))).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Start run' })).toHaveProperty('disabled', disabled)
  })

  it('shows the server’s reason when a run cannot start', async () => {
    serve({
      [`POST ${TASK_PATH}/agent-runs`]: () =>
        json(409, { title: 'Conflict', status: 409, detail: 'The monthly AI budget is used up.' }),
    })
    renderPanel()
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Run agent' }))
    await user.click(await screen.findByRole('button', { name: 'Start run' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('The monthly AI budget is used up.')
  })

  it('follows a run until it ends, then stops asking', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let status = 'RUNNING'
    const step = { step: 1, kind: 'TOOL', toolName: 'search_knowledge', outcome: 'OK' }
    const calls = serve({
      [`GET ${TASK_PATH}/agent-runs`]: () => json(200, [run({ status })]),
      [`GET ${BASE}/agent-runs/run-1`]: () => json(200, run({ status, steps: [step] })),
    })
    renderPanel('MEMBER', false, { status: 'IN_PROGRESS' })

    const area = await agentArea()
    expect(await within(area).findByText(/Running/)).toBeInTheDocument()
    expect(await within(area).findByText(/search_knowledge/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Run agent' })).not.toBeInTheDocument()

    status = 'SUCCEEDED'
    await act(() => vi.advanceTimersByTimeAsync(3100))
    expect(await within(area).findByText(/Succeeded/)).toBeInTheDocument()
    await act(() => vi.advanceTimersByTimeAsync(500))
    const asked = calls.filter((call) => call.key.includes('agent-runs')).length
    await act(() => vi.advanceTimersByTimeAsync(10_000))
    expect(calls.filter((call) => call.key.includes('agent-runs'))).toHaveLength(asked)
    // The task changed on the server, so it is loaded again.
    expect(calls.some((call) => call.key === `GET ${TASK_PATH}`)).toBe(true)
  })

  it('says why a run stopped', async () => {
    const stopped = run({ status: 'NEEDS_INPUT', reason: 'Which payment provider?' })
    serve({
      [`GET ${TASK_PATH}/agent-runs`]: () => json(200, [stopped]),
      [`GET ${BASE}/agent-runs/run-1`]: () => json(200, stopped),
    })
    renderPanel()

    expect(await screen.findByText('Which payment provider?')).toBeInTheDocument()
    expect(screen.getByText(/Needs input/)).toBeInTheDocument()
  })

  it('shows failed checks first and lets a file be copied', async () => {
    serve({
      [`GET ${TASK_PATH}/agent-runs`]: () => json(200, [run()]),
      [`GET ${BASE}/agent-runs/run-1`]: () => json(200, run({ submission })),
    })
    renderPanel('MEMBER', false, { status: 'IN_REVIEW' })
    const user = userEvent.setup()

    const work = await screen.findByRole('region', { name: 'Submitted work' })
    const headings = within(work).getAllByRole('heading').map((heading) => heading.textContent)
    expect(headings[0]).toBe('Failed checks')
    expect(headings).toEqual(['Failed checks', 'Acceptance criteria', 'Summary', 'Plan', 'Files'])
    expect(within(work).getByText('A file path leaves the project.')).toBeInTheDocument()
    expect(within(work).queryByText('The submission has the right shape.')).not.toBeInTheDocument()
    expect(within(work).getByText('Not met')).toBeInTheDocument()
    await user.click(within(work).getByRole('button', { name: 'Copy src/Booking.java' }))
    expect(await navigator.clipboard.readText()).toBe('class Booking {}')
    expect(within(work).getByRole('button', { name: 'Download src/Booking.java' })).toBeInTheDocument()
  })

  const showRun = (finished: ReturnType<typeof run>, role: Role = 'MEMBER', readOnly = false) => {
    serve({
      [`GET ${TASK_PATH}/agent-runs`]: () => json(200, [finished]),
      [`GET ${BASE}/agent-runs/${finished.id}`]: () => json(200, finished),
    })
    renderPanel(role, readOnly, { status: 'IN_REVIEW' })
  }

  const withFiles = (files: { path: string; content: string }[]) =>
    run({ id: '12345678-aaaa', submission: { ...submission, content: { ...submission.content, files } } })

  function watchDownloads() {
    const downloads: string[] = []
    URL.createObjectURL = vi.fn(() => 'blob:zip')
    URL.revokeObjectURL = vi.fn()
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      downloads.push(this.download)
    })
    return downloads
  }

  it('downloads the draft files as one zip, also for a viewer', async () => {
    showRun(withFiles([{ path: 'src/Booking.java', content: 'class Booking {}' }]), 'VIEWER', true)
    const user = userEvent.setup()
    const downloads = watchDownloads()

    await user.click(await screen.findByRole('button', { name: 'Download as ZIP' }))

    expect(downloads).toEqual(['task-cccccccc-run-12345678.zip'])
    expect(vi.mocked(URL.createObjectURL).mock.calls[0][0]).toMatchObject({ type: 'application/zip' })
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:zip')
    expect(screen.queryByText(/Left out of the zip/)).not.toBeInTheDocument()
  })

  it('reports files left out of the zip', async () => {
    showRun(
      withFiles([
        { path: 'a.txt', content: '1' },
        { path: '..', content: '2' },
      ]),
    )
    const user = userEvent.setup()
    const downloads = watchDownloads()

    await user.click(await screen.findByRole('button', { name: 'Download as ZIP' }))

    expect(downloads).toHaveLength(1)
    expect(screen.getByText('Left out of the zip, because the path can’t be used safely: ..')).toBeInTheDocument()
  })

  it('offers no zip when there are no draft files', async () => {
    showRun(withFiles([]))

    await screen.findByRole('region', { name: 'Submitted work' })
    expect(screen.queryByRole('button', { name: 'Download as ZIP' })).not.toBeInTheDocument()
  })

  it('hides review actions while an agent is working', async () => {
    const working = run({ status: 'RUNNING' })
    serve({
      [`GET ${TASK_PATH}/agent-runs`]: () => json(200, [working]),
      [`GET ${BASE}/agent-runs/run-1`]: () => json(200, working),
    })
    renderPanel('MEMBER', false, { status: 'IN_PROGRESS' })

    const review = await screen.findByRole('region', { name: 'Review' })
    expect(await within(review).findByText(/An agent is working on this task/)).toBeInTheDocument()
    expect(within(review).queryByRole('button', { name: 'Submit for review' })).not.toBeInTheDocument()
  })

  it('names the agent in the review history', async () => {
    serve({
      [`GET ${TASK_PATH}/reviews`]: () =>
        page([
          {
            id: 'review-1',
            taskId: TASK,
            action: 'SUBMITTED',
            actorName: 'Asha',
            actorId: USER,
            approvalBasis: null,
            selfApproved: false,
            comment: null,
            createdAt: '2026-11-29T10:00:00Z',
            agentRun: { runId: 'run-1', agentName: 'Backend agent', provider: 'groq', model: 'openai/gpt-oss-20b' },
          },
        ]),
    })
    renderPanel()

    expect(await screen.findByText(/Asha submitted work by Backend agent \(openai\/gpt-oss-20b\)/)).toBeInTheDocument()
  })

  it('lets a viewer read the contract without changing or running anything', async () => {
    serve()
    renderPanel('VIEWER', true)

    expect(await screen.findByText('Let guests book')).toBeInTheDocument()
    expect(screen.getByText('A booking is saved')).toBeInTheDocument()
    for (const name of ['Edit contract', 'Draft contract', 'Run agent']) {
      expect(screen.queryByRole('button', { name })).not.toBeInTheDocument()
    }
  })
})
