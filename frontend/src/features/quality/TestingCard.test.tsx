import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../../api/schema'
import { CurrentOrgContext } from '../organizations/useOrganizations'
import { ProjectFormDialog } from '../projects/ProjectFormDialog'
import { MyReviewsPage } from '../reviews/MyReviewsPage'
import { TaskListPage } from '../tasks/TaskListPage'
import { TASK_STATUSES } from '../tasks/useTasks'
import { TestingCard } from './TestingCard'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: {
      getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }),
    },
  },
}))

type Role = components['schemas']['Role']
type Task = components['schemas']['Task']
type TestCase = components['schemas']['TestCase']
type TestRound = components['schemas']['TestRound']

const ORG = '11111111-1111-4111-8111-111111111111'
const PROJECT = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
const TASK = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
const ASHA = 'dddddddd-dddd-4ddd-8ddd-dddddddddddd'
const CASE = 'eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee'
const BACKEND = '77777777-7777-4777-8777-777777777777'
const BASE = `/organizations/${ORG}`
const TASK_PATH = `${BASE}/tasks/${TASK}`
const ROUNDS = `GET ${TASK_PATH}/test-rounds`
const SIGN_OFF = `POST ${TASK_PATH}/test-rounds/current/sign-off`
const CASES = `POST ${TASK_PATH}/test-rounds/current/cases`
const RESULT = `PUT ${TASK_PATH}/test-rounds/current/cases/${CASE}/result`
const QA_RUN = `POST ${TASK_PATH}/test-rounds/current/qa-run`

const task = (overrides: Partial<Task> = {}): Task => ({
  id: TASK,
  organizationId: ORG,
  projectId: PROJECT,
  title: 'Add invite API',
  description: null,
  status: 'IN_TESTING',
  priority: 'MEDIUM',
  assigneeId: null,
  dueDate: null,
  responsibleJobRoleId: BACKEND,
  createdBy: ASHA,
  createdAt: '2026-11-20T10:00:00Z',
  updatedAt: '2026-11-21T10:00:00Z',
  version: 4,
  type: 'TASK',
  testingMode: 'DEFAULT',
  ...overrides,
})

const testCase = (overrides: Partial<TestCase> = {}): TestCase => ({
  id: CASE,
  position: 0,
  title: 'Invite a member',
  steps: 'Open Team',
  expectedResult: 'An invite is listed',
  result: 'PENDING',
  resultNote: null,
  source: 'AGENT',
  updatedBy: null,
  updatedAt: '2026-11-22T10:00:00Z',
  ...overrides,
})

const round = (overrides: Partial<TestRound> = {}): TestRound => ({
  id: 'ffffffff-ffff-4fff-8fff-ffffffffffff',
  number: 1,
  status: 'OPEN',
  testedSha: null,
  startSha: null,
  qaRunId: null,
  testsPassed: null,
  testsFailed: null,
  testsSkipped: null,
  lintPassed: null,
  outputTail: null,
  note: null,
  signedOffBy: null,
  signedOffAt: null,
  createdAt: '2026-11-22T10:00:00Z',
  version: 3,
  cases: [testCase()],
  ...overrides,
})

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

const page = (items: unknown[]) => json(200, { items, page: 0, size: 100, totalItems: items.length })

type Handler = () => Response

function serve(routes: Record<string, Handler>) {
  const calls: { key: string; body: unknown }[] = []
  const all: Record<string, Handler> = {
    [`GET ${TASK_PATH}/agent-runs`]: () => json(200, []),
    [`GET ${TASK_PATH}/pull-request`]: () => json(404, { title: 'Not Found', status: 404 }),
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

const organization = (role: Role) => ({
  id: ORG,
  name: 'Acme Labs',
  slug: 'acme-labs',
  allowSelfApproval: true,
  role,
  createdBy: ASHA,
  createdAt: '2026-11-20T10:00:00Z',
  updatedAt: '2026-11-20T10:00:00Z',
  version: 0,
})

function wrap(node: React.ReactNode, path = '/', role: Role = 'MEMBER') {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <CurrentOrgContext.Provider value={organization(role)}>
        <MemoryRouter initialEntries={[path]}>{node}</MemoryRouter>
      </CurrentOrgContext.Provider>
    </QueryClientProvider>,
  )
}

const card = (props: { readOnly?: boolean; task?: Task; onTaskChanged?: () => void } = {}) =>
  wrap(
    <TestingCard
      orgId={ORG}
      task={props.task ?? task()}
      readOnly={props.readOnly ?? false}
      onTaskChanged={props.onTaskChanged}
    />,
  )

const rounds = (canSignOff: boolean, ...list: TestRound[]) => () => json(200, { rounds: list, canSignOff })

describe('testing card', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('shows the round, its automated results and cases', async () => {
    serve({
      [ROUNDS]: rounds(
        true,
        round({ number: 2, testedSha: 'abc1234def', testsPassed: 11, testsFailed: 1, testsSkipped: 0, lintPassed: true }),
        round({ id: '00000000-0000-4000-8000-000000000001', number: 1, status: 'FAILED', note: 'Broken link' }),
      ),
    })

    card()

    const section = await screen.findByRole('region', { name: 'Testing' })
    expect(await within(section).findByText('Round 2')).toBeInTheDocument()
    expect(section).toHaveTextContent('abc1234')
    expect(section).toHaveTextContent('11 passed, 1 failed, 0 skipped')
    expect(section).toHaveTextContent('Invite a member')
    expect(section).toHaveTextContent('An invite is listed')
    expect(within(section).getByText('Round 1: Failed')).toBeInTheDocument()
  })

  it('shows nothing for a task that was never tested', async () => {
    const calls = serve({ [ROUNDS]: rounds(false) })

    card({ task: task({ status: 'TODO' }) })

    await waitFor(() => expect(calls.some((call) => call.key === ROUNDS)).toBe(true))
    expect(screen.queryByRole('region', { name: 'Testing' })).toBeNull()
  })

  it('blocks Pass while a case is pending and says why', async () => {
    serve({ [ROUNDS]: rounds(true, round()) })

    card()

    expect(await screen.findByRole('button', { name: 'Pass testing' })).toBeDisabled()
    expect(screen.getByText('Mark every test case before passing.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Fail testing' })).toBeDisabled()
  })

  it('records a result with its note', async () => {
    const calls = serve({
      [ROUNDS]: rounds(true, round()),
      [RESULT]: () => json(200, round({ cases: [testCase({ result: 'FAIL' })] })),
    })
    const user = userEvent.setup()

    card()
    await user.type(await screen.findByLabelText('Result note for Invite a member'), 'No email')
    await user.click(screen.getByRole('button', { name: 'Mark Invite a member as failed' }))

    await waitFor(() =>
      expect(calls.find((call) => call.key === RESULT)?.body).toEqual({ result: 'FAIL', note: 'No email' }),
    )
  })

  it('needs a note to pass failing automated tests, then signs off at the tested commit', async () => {
    const calls = serve({
      [ROUNDS]: rounds(true, round({ testsPassed: 1, testsFailed: 2, testedSha: 'abc1234', cases: [testCase({ result: 'PASS' })] })),
      [`GET ${TASK_PATH}/pull-request`]: () =>
        json(200, {
          id: CASE, number: 5, url: 'https://github.com/acme/shop/pull/5', state: 'OPEN', branch: 'pb/x',
          headSha: 'abc1234', approvedSha: null,
        }),
      [SIGN_OFF]: () => json(200, round({ status: 'PASSED' })),
    })
    const changed = vi.fn()
    const user = userEvent.setup()

    card({ onTaskChanged: changed })
    const pass = await screen.findByRole('button', { name: 'Pass testing' })
    expect(pass).toBeDisabled()
    expect(screen.getByText('Failing automated tests need a note.')).toBeInTheDocument()
    expect(await screen.findByRole('link', { name: 'abc1234' })).toHaveAttribute(
      'href',
      'https://github.com/acme/shop/commit/abc1234',
    )

    await user.type(screen.getByLabelText('Testing note'), 'Known flaky test')
    await waitFor(() => expect(pass).toBeEnabled())
    await user.click(pass)

    await waitFor(() => expect(changed).toHaveBeenCalled())
    expect(calls.find((call) => call.key === SIGN_OFF)?.body).toEqual({
      outcome: 'PASSED',
      note: 'Known flaky test',
      headSha: 'abc1234',
      version: 3,
    })
  })

  it('shows why a sign-off was refused', async () => {
    serve({
      [ROUNDS]: rounds(true, round({ cases: [testCase({ result: 'FAIL' })] })),
      [SIGN_OFF]: () =>
        json(409, {
          title: 'Conflict', status: 409,
          detail: 'The pull request changed. Look at the new commits and test again.',
        }),
    })
    const user = userEvent.setup()

    card()
    expect(await screen.findByRole('button', { name: 'Pass testing' })).toBeDisabled()
    await user.click(screen.getByRole('button', { name: 'Fail testing' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('The pull request changed.')
  })

  it('shows results without sign-off buttons to someone who cannot sign off', async () => {
    serve({ [ROUNDS]: rounds(false, round({ cases: [testCase({ result: 'PASS' })] })) })

    card()

    expect(await screen.findByText('Invite a member')).toBeInTheDocument()
    expect(screen.getByText('Pass')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Pass testing' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Mark Invite a member as passed' })).toBeNull()
    expect(screen.getByRole('button', { name: 'Add test case' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Run QA agent' })).toBeInTheDocument()
  })

  it('is read only for a viewer', async () => {
    serve({ [ROUNDS]: rounds(false, round()) })

    card({ readOnly: true })

    expect(await screen.findByText('Invite a member')).toBeInTheDocument()
    expect(screen.queryByRole('button')).toBeNull()
  })

  it('adds a test case and starts the QA agent', async () => {
    const calls = serve({
      [ROUNDS]: rounds(false, round({ cases: [] })),
      [CASES]: () => json(200, round()),
      [QA_RUN]: () => json(202, {}),
    })
    const user = userEvent.setup()

    card()
    await user.click(await screen.findByRole('button', { name: 'Add test case' }))
    await user.type(screen.getByLabelText('Case title'), 'Expired invite')
    await user.type(screen.getByLabelText('Expected result'), 'It is refused')
    await user.click(screen.getByRole('button', { name: 'Save case' }))
    await waitFor(() =>
      expect(calls.find((call) => call.key === CASES)?.body).toEqual({
        title: 'Expired invite', steps: null, expectedResult: 'It is refused',
      }),
    )
    await user.click(screen.getByRole('button', { name: 'Run QA agent' }))
    await waitFor(() => expect(calls.some((call) => call.key === QA_RUN)).toBe(true))
  })
})

describe('testing elsewhere', () => {
  afterEach(() => vi.unstubAllGlobals())

  const projectRoutes = (current: Task): Record<string, Handler> => ({
    [`GET ${BASE}/projects/${PROJECT}`]: () =>
      json(200, {
        id: PROJECT, organizationId: ORG, name: 'Portal', description: null, status: 'ACTIVE', createdBy: ASHA,
        createdAt: '2026-11-20T10:00:00Z', updatedAt: '2026-11-21T10:00:00Z', version: 1,
        testingRequiredForCode: true,
      }),
    [`GET ${BASE}/members`]: () => page([]),
    [`GET ${BASE}/job-roles`]: () =>
      page([{ id: BACKEND, organizationId: ORG, name: 'Backend', active: true, version: 0,
        createdAt: '2026-11-20T10:00:00Z', updatedAt: '2026-11-20T10:00:00Z' }]),
    [`GET ${BASE}/projects/${PROJECT}/tasks`]: () => page([current]),
    [`GET ${TASK_PATH}/reviews`]: () => page([]),
    [ROUNDS]: rounds(false),
  })

  const tasksPage = () =>
    wrap(
      <Routes>
        <Route path="/orgs/:orgId/projects/:projectId" element={<TaskListPage />} />
      </Routes>,
      `/orgs/${ORG}/projects/${PROJECT}`,
    )

  it('places In testing between In progress and In review', () => {
    expect(TASK_STATUSES).toEqual([
      'BACKLOG', 'TODO', 'IN_PROGRESS', 'IN_TESTING', 'IN_REVIEW', 'APPROVED', 'DONE',
    ])
  })

  it('changes the testing mode of a task', async () => {
    const calls = serve({
      ...projectRoutes(task({ status: 'TODO' })),
      [`PATCH ${TASK_PATH}`]: () => json(200, task({ status: 'TODO', testingMode: 'ON', version: 5 })),
    })
    const user = userEvent.setup()

    tasksPage()
    await user.click(await screen.findByRole('button', { name: 'Add invite API' }))
    const dialog = screen.getByRole('dialog', { name: 'Edit task' })
    const select = within(dialog).getByLabelText('Testing')
    expect(within(select).getAllByRole('option').map((option) => option.textContent)).toEqual([
      'Project default', 'On', 'Off',
    ])
    await user.selectOptions(select, 'On')
    await user.click(within(dialog).getByRole('button', { name: 'Save changes' }))

    await waitFor(() =>
      expect(calls.find((call) => call.key === `PATCH ${TASK_PATH}`)?.body).toEqual({
        version: 4, testingMode: 'ON',
      }),
    )
  })

  it('locks testing for a task in testing and offers no Off for a defect', async () => {
    serve(projectRoutes(task({ type: 'DEFECT', severity: 'HIGH' })))
    const user = userEvent.setup()

    tasksPage()
    await user.click(await screen.findByRole('button', { name: 'Add invite API' }))
    const select = within(screen.getByRole('dialog', { name: 'Edit task' })).getByLabelText('Testing')

    expect(select).toBeDisabled()
    expect(within(select).queryByRole('option', { name: 'Off' })).toBeNull()
  })

  it('lists testing sign-offs on My reviews', async () => {
    serve({
      ...projectRoutes(task()),
      [`GET ${BASE}/reviews/mine`]: () => page([]),
      [`GET ${BASE}/reviews/testing`]: () =>
        page([{ task: task(), projectName: 'Portal', submittedByName: 'Asha',
          submittedAt: '2026-11-22T10:00:00Z', roundNumber: 2 }]),
    })
    const user = userEvent.setup()

    wrap(<MyReviewsPage />)

    const section = await screen.findByRole('region', { name: 'Testing' })
    expect(section).toHaveTextContent('Add invite API')
    expect(section).toHaveTextContent('Round 2')
    await user.click(within(section).getByRole('button', { name: 'Add invite API' }))
    expect(screen.getByRole('dialog', { name: 'Edit task' })).toBeInTheDocument()
  })

  it('switches testing for code tasks off in the project settings', async () => {
    const calls = serve({
      [`PATCH ${BASE}/projects/${PROJECT}`]: () => json(200, {}),
    })
    const user = userEvent.setup()

    wrap(
      <ProjectFormDialog
        orgId={ORG}
        project={{
          id: PROJECT, organizationId: ORG, name: 'Portal', description: null, status: 'ACTIVE', createdBy: ASHA,
          createdAt: '2026-11-20T10:00:00Z', updatedAt: '2026-11-21T10:00:00Z', version: 1,
          testingRequiredForCode: true,
        }}
        onClose={() => {}}
      />,
    )
    const box = screen.getByRole('checkbox', { name: 'Code tasks need testing' })
    expect(box).toBeChecked()
    await user.click(box)
    await user.click(screen.getByRole('button', { name: 'Save changes' }))

    await waitFor(() =>
      expect(calls.find((call) => call.key === `PATCH ${BASE}/projects/${PROJECT}`)?.body).toEqual({
        name: 'Portal', description: null, testingRequiredForCode: false, version: 1,
      }),
    )
  })
})
