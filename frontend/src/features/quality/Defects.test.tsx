import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { TaskListPage } from '../tasks/TaskListPage'
import { DefectsPage } from './DefectsPage'
import {
  BACKEND, BASE, DEFECT, PROJECT, PROJECT_PATH, TASK, defect, json, page, renderAt, serve, task,
} from './testSupport'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: {
      getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }),
    },
  },
}))

const LIST = `GET ${PROJECT_PATH}/tasks`
const CREATE = `POST ${PROJECT_PATH}/tasks`
const REPORT = `POST ${BASE}/tasks/${TASK}/defects`
const TASK_DEFECTS = `GET ${BASE}/tasks/${TASK}/defects`

const projectPages = (path: string, role: 'OWNER' | 'VIEWER' = 'OWNER') =>
  renderAt(
    <Routes>
      <Route path="/orgs/:orgId/projects/:projectId" element={<TaskListPage />} />
      <Route path="/orgs/:orgId/projects/:projectId/defects" element={<DefectsPage />} />
    </Routes>,
    path,
    role,
  )

const defectsPage = (role?: 'OWNER' | 'VIEWER') =>
  projectPages(`/orgs/11111111-1111-4111-8111-111111111111/projects/${PROJECT}/defects`, role)
const tasksPage = () => projectPages(`/orgs/11111111-1111-4111-8111-111111111111/projects/${PROJECT}`)

describe('defects', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('lists open defects first and filters by state and severity', async () => {
    const calls = serve({ [LIST]: () => page([defect()]) })
    const user = userEvent.setup()

    defectsPage()

    const row = (await screen.findByRole('button', { name: 'Invite fails' })).closest('tr')!
    expect(row).toHaveTextContent('High')
    expect(row).toHaveTextContent('Backlog')
    const asked = () => calls.filter((call) => call.key === LIST).at(-1)!.query
    expect(asked()).toContain('type=DEFECT')
    expect(asked()).toContain('open=true')

    await user.selectOptions(screen.getByLabelText('Severity'), 'Critical')
    await waitFor(() => expect(asked()).toContain('severity=CRITICAL'))
    await user.selectOptions(screen.getByLabelText('State'), 'Closed')
    await waitFor(() => expect(asked()).toContain('open=false'))
    await user.selectOptions(screen.getByLabelText('State'), 'All')
    await waitFor(() => expect(asked()).not.toContain('open='))
  })

  it('creates a new defect, which needs a severity', async () => {
    const calls = serve({ [LIST]: () => page([]), [CREATE]: () => json(201, defect()) })
    const user = userEvent.setup()

    defectsPage()
    await user.click(await screen.findByRole('button', { name: 'New defect' }))
    const dialog = screen.getByRole('dialog', { name: 'New defect' })
    await within(dialog).findByRole('option', { name: 'Backend' })
    await user.type(within(dialog).getByLabelText('Title'), 'Invite fails')
    await user.selectOptions(within(dialog).getByLabelText('Responsible role'), 'Backend')
    await user.click(within(dialog).getByRole('button', { name: 'Create defect' }))

    expect(within(dialog).getByText('Choose a severity.')).toBeInTheDocument()
    expect(calls.some((call) => call.key === CREATE)).toBe(false)

    await user.selectOptions(within(dialog).getByLabelText('Severity'), 'High')
    await user.type(within(dialog).getByLabelText('Steps to reproduce'), 'Send an invite')
    await user.click(within(dialog).getByRole('button', { name: 'Create defect' }))

    await waitFor(() =>
      expect(calls.find((call) => call.key === CREATE)?.body).toEqual({
        title: 'Invite fails', description: null, status: 'BACKLOG', priority: 'MEDIUM', assigneeId: null,
        dueDate: null, responsibleJobRoleId: BACKEND, type: 'DEFECT', severity: 'HIGH',
        stepsToReproduce: 'Send an invite', expectedResult: null, actualResult: null,
      }),
    )
  })

  it('offers viewers no way to create one', async () => {
    serve({ [LIST]: () => page([]) })

    defectsPage('VIEWER')

    expect(await screen.findByText('No open defects')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'New defect' })).toBeNull()
  })

  it('reports a defect from a done task and opens it', async () => {
    const calls = serve({
      [LIST]: () => page([task()]),
      [`GET ${BASE}/tasks/${TASK}/reviews`]: () => page([]),
      [TASK_DEFECTS]: () => json(200, []),
      [REPORT]: () => json(201, defect({ title: 'Defect: Add invite API', defectOfTaskId: TASK })),
    })
    const user = userEvent.setup()

    tasksPage()
    await user.click(await screen.findByRole('button', { name: 'Add invite API' }))
    await user.click(await screen.findByRole('button', { name: 'Report defect' }))
    const dialog = screen.getByRole('dialog', { name: 'Report defect' })
    expect(within(dialog).getByLabelText('Title')).toHaveValue('Defect: Add invite API')
    await user.click(within(dialog).getByRole('button', { name: 'Report' }))
    expect(within(dialog).getByText('Choose a severity.')).toBeInTheDocument()
    expect(calls.some((call) => call.key === REPORT)).toBe(false)

    await user.selectOptions(within(dialog).getByLabelText('Severity'), 'Critical')
    await user.type(within(dialog).getByLabelText('Actual result'), 'An error')
    await user.click(within(dialog).getByRole('button', { name: 'Report' }))

    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Report defect' })).toBeNull())
    expect(calls.find((call) => call.key === REPORT)?.body).toEqual({
      title: 'Defect: Add invite API', severity: 'CRITICAL', stepsToReproduce: null, expectedResult: null,
      actualResult: 'An error',
    })
    const opened = screen.getAllByRole('dialog', { name: 'Edit task' }).at(-1)!
    expect(within(opened).getByLabelText('Title')).toHaveValue('Defect: Add invite API')
  })

  it('marks defects in the task list and edits their details', async () => {
    const calls = serve({
      [LIST]: () => page([defect()]),
      [`GET ${BASE}/tasks/${DEFECT}/reviews`]: () => page([]),
      [`PATCH ${BASE}/tasks/${DEFECT}`]: () => json(200, defect({ severity: 'LOW', version: 5 })),
    })
    const user = userEvent.setup()

    tasksPage()
    const row = (await screen.findByRole('button', { name: 'Invite fails' })).closest('tr')!
    expect(row).toHaveTextContent('Defect, High')
    await user.click(within(row).getByRole('button', { name: 'Invite fails' }))
    const dialog = screen.getByRole('dialog', { name: 'Edit task' })
    await user.selectOptions(within(dialog).getByLabelText('Severity'), 'Low')
    await user.type(within(dialog).getByLabelText('Expected result'), 'A mail')
    await user.click(within(dialog).getByRole('button', { name: 'Save changes' }))

    await waitFor(() =>
      expect(calls.find((call) => call.key === `PATCH ${BASE}/tasks/${DEFECT}`)?.body).toEqual({
        version: 4, severity: 'LOW', expectedResult: 'A mail',
      }),
    )
  })

  it('links a defect and its source task both ways', async () => {
    serve({
      [LIST]: () => page([defect({ defectOfTaskId: TASK })]),
      [`GET ${BASE}/tasks/${DEFECT}/reviews`]: () => page([]),
      [`GET ${BASE}/tasks/${TASK}`]: () => json(200, task()),
      [`GET ${BASE}/tasks/${TASK}/reviews`]: () => page([]),
      [TASK_DEFECTS]: () => json(200, [defect({ defectOfTaskId: TASK })]),
    })
    const user = userEvent.setup()

    defectsPage()
    await user.click(await screen.findByRole('button', { name: 'Invite fails' }))
    await user.click(await screen.findByRole('button', { name: 'Defect of Add invite API' }))
    const source = screen.getAllByRole('dialog', { name: 'Edit task' }).at(-1)!
    const list = await within(source).findByRole('region', { name: 'Defects' })

    expect(await within(list).findByRole('button', { name: 'Invite fails' })).toBeInTheDocument()
  })
})
