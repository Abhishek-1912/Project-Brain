import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../../api/schema'
import { releaseFileName } from './releaseFile'
import { ReleaseDetail } from './ReleaseDetail'
import { ReleasesPage } from './ReleasesPage'
import { ASHA, BASE, ORG, PROJECT, PROJECT_PATH, TASK, DEFECT, json, renderAt, serve, type Handler } from './testSupport'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: {
      getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }),
    },
  },
}))

type Release = components['schemas']['Release']

const RELEASE = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'
const PATH = `${BASE}/releases/${RELEASE}`
const GET = `GET ${PATH}`
const AVAILABLE = `GET ${PROJECT_PATH}/releases/available-items`

const item = (id: string, title: string): components['schemas']['ReleaseItem'] => ({
  id, title, type: 'TASK', severity: null, status: 'DONE',
})

const release = (overrides: Partial<Release> = {}): Release => ({
  id: RELEASE,
  projectId: PROJECT,
  name: 'v1',
  status: 'DRAFT',
  notes: null,
  createdBy: ASHA,
  createdAt: '2026-11-25T10:00:00Z',
  signedOffBy: null,
  signedOffAt: null,
  gitTag: null,
  tagSha: null,
  githubReleaseUrl: null,
  githubError: null,
  version: 2,
  items: [item(TASK, 'Add invite API')],
  ...overrides,
})

const signed = (overrides: Partial<Release> = {}) =>
  release({ status: 'SIGNED_OFF', signedOffAt: '2026-11-26T10:00:00Z', signedOffBy: ASHA, notes: '# v1', ...overrides })

function open(routes: Record<string, Handler>, role: 'OWNER' | 'ADMIN' | 'MEMBER' = 'OWNER', path?: string) {
  const calls = serve({ [AVAILABLE]: () => json(200, []), ...routes })
  renderAt(
    <Routes>
      <Route path="/orgs/:orgId/projects/:projectId/releases" element={<ReleasesPage />} />
      <Route path="/orgs/:orgId/projects/:projectId/releases/:releaseId" element={<ReleaseDetail />} />
    </Routes>,
    path ?? `/orgs/${ORG}/projects/${PROJECT}/releases/${RELEASE}`,
    role,
  )
  return calls
}

describe('releases', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('lists releases and creates one, then opens it', async () => {
    const calls = open(
      {
        [`GET ${PROJECT_PATH}/releases`]: () =>
          json(200, [{ ...signed({ name: 'v0' }), itemCount: 3, items: undefined }]),
        [`POST ${PROJECT_PATH}/releases`]: () => json(201, release({ items: [] })),
        [GET]: () => json(200, release({ items: [] })),
      },
      'ADMIN',
      `/orgs/${ORG}/projects/${PROJECT}/releases`,
    )
    const user = userEvent.setup()

    const row = (await screen.findByRole('link', { name: 'v0' })).closest('tr')!
    expect(row).toHaveTextContent('Signed off')
    expect(row).toHaveTextContent('3')
    await user.type(screen.getByLabelText('New release name'), 'v1')
    await user.click(screen.getByRole('button', { name: 'Create release' }))

    expect(await screen.findByRole('heading', { name: 'v1' })).toBeInTheDocument()
    expect(calls.find((call) => call.key === `POST ${PROJECT_PATH}/releases`)?.body).toEqual({ name: 'v1' })
  })

  it('picks items from the release and the available tasks', async () => {
    const calls = open({
      [GET]: () => json(200, release()),
      [AVAILABLE]: () => json(200, [item(DEFECT, 'Fix mail')]),
      [`PUT ${PATH}/items`]: () => json(200, release({ version: 3 })),
    })
    const user = userEvent.setup()

    expect(await screen.findByRole('checkbox', { name: /Add invite API/ })).toBeChecked()
    await user.click(await screen.findByRole('checkbox', { name: /Fix mail/ }))
    expect(screen.getByText('Save your changes before signing off.')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Save items' }))

    await waitFor(() =>
      expect(calls.find((call) => call.key === `PUT ${PATH}/items`)?.body).toEqual({
        taskIds: [TASK, DEFECT], version: 2,
      }),
    )
  })

  it('drafts notes, asks before replacing them, improves and saves', async () => {
    const calls = open({
      [GET]: () => json(200, release()),
      [`POST ${PATH}/notes/draft`]: () => json(200, { notes: 'Draft text' }),
      [`POST ${PATH}/notes/improve`]: () => json(200, { notes: 'Better text' }),
      [`PATCH ${PATH}`]: () => json(200, release({ notes: 'Better text', version: 3 })),
    })
    const user = userEvent.setup()

    const editor = await screen.findByLabelText('Release notes')
    expect(screen.getByRole('button', { name: 'Improve with AI' })).toBeDisabled()
    await user.click(screen.getByRole('button', { name: 'Draft notes' }))
    await waitFor(() => expect(editor).toHaveValue('Draft text'))

    await user.click(screen.getByRole('button', { name: 'Improve with AI' }))
    expect(calls.some((call) => call.key === `POST ${PATH}/notes/improve`)).toBe(false)
    await user.click(
      within(screen.getByRole('dialog', { name: 'Replace the notes?' })).getByRole('button', { name: 'Replace notes' }),
    )
    await waitFor(() => expect(editor).toHaveValue('Better text'))
    expect(calls.find((call) => call.key === `POST ${PATH}/notes/improve`)?.body).toEqual({ draft: 'Draft text' })

    await user.click(screen.getByRole('button', { name: 'Save notes' }))
    await waitFor(() =>
      expect(calls.find((call) => call.key === `PATCH ${PATH}`)?.body).toEqual({ notes: 'Better text', version: 2 }),
    )
  })

  it('keeps the typed notes when replacing is declined', async () => {
    const calls = open({ [GET]: () => json(200, release({ notes: 'Mine' })) })
    const user = userEvent.setup()

    await screen.findByLabelText('Release notes')
    await user.click(screen.getByRole('button', { name: 'Draft notes' }))
    await user.click(screen.getByRole('button', { name: 'Keep my notes' }))

    expect(screen.getByLabelText('Release notes')).toHaveValue('Mine')
    expect(calls.some((call) => call.key === `POST ${PATH}/notes/draft`)).toBe(false)
  })

  it('hides sign-off from an admin', async () => {
    open({ [GET]: () => json(200, release()) }, 'ADMIN')

    expect(await screen.findByRole('button', { name: 'Draft notes' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Sign off' })).toBeNull()
  })

  it('is read only for a member', async () => {
    open({ [GET]: () => json(200, release({ notes: 'Notes here' })) }, 'MEMBER')

    expect(await screen.findByText('Notes here')).toBeInTheDocument()
    expect(screen.getByText('Add invite API')).toBeInTheDocument()
    expect(screen.queryByRole('checkbox')).toBeNull()
    expect(screen.queryByRole('button', { name: 'Draft notes' })).toBeNull()
    expect(screen.getByRole('button', { name: 'Download as Markdown' })).toBeInTheDocument()
  })

  it('asks again when open defects need confirming', async () => {
    let attempts = 0
    const calls = open({
      [GET]: () => json(200, release()),
      [`POST ${PATH}/sign-off`]: () =>
        ++attempts === 1
          ? json(409, {
              title: 'Conflict', status: 409, code: 'OPEN_DEFECTS',
              detail: 'Open critical or high defects: Invite fails. Confirm to sign off anyway.',
            })
          : json(200, signed()),
    })
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Sign off' }))
    const dialog = screen.getByRole('dialog', { name: 'Sign off v1?' })
    await user.click(within(dialog).getByRole('button', { name: 'Sign off release' }))
    expect(await within(dialog).findByText(/Invite fails/)).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: 'Sign off anyway' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(calls.filter((call) => call.key === `POST ${PATH}/sign-off`).map((call) => call.body)).toEqual([
      { confirmOpenDefects: false, version: 2 },
      { confirmOpenDefects: true, version: 2 },
    ])
    expect(await screen.findByText('Signed off')).toBeInTheDocument()
  })

  it('shows why sign-off was refused', async () => {
    open({
      [GET]: () => json(200, release()),
      [`POST ${PATH}/sign-off`]: () =>
        json(409, { title: 'Conflict', status: 409, detail: 'Some items have not passed testing: Add invite API.' }),
    })
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Sign off' }))
    await user.click(screen.getByRole('button', { name: 'Sign off release' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Some items have not passed testing')
    expect(screen.queryByRole('button', { name: 'Sign off anyway' })).toBeNull()
  })

  it('shows the tag and release, with Retry only after a GitHub error', async () => {
    const calls = open({
      [GET]: () => json(200, signed({ gitTag: 'v1', githubError: 'GitHub could not publish the release. Try again.' })),
      [`POST ${PATH}/github/retry`]: () =>
        json(200, signed({ gitTag: 'v1', githubReleaseUrl: 'https://github.com/acme/shop/releases/tag/v1' })),
    })
    const user = userEvent.setup()

    expect(await screen.findByText(/could not publish/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save notes' })).toBeNull()
    await user.click(screen.getByRole('button', { name: 'Retry GitHub' }))

    expect(await screen.findByRole('link', { name: 'GitHub release' })).toHaveAttribute(
      'href', 'https://github.com/acme/shop/releases/tag/v1',
    )
    expect(screen.queryByRole('button', { name: 'Retry GitHub' })).toBeNull()
    expect(calls.some((call) => call.key === `POST ${PATH}/github/retry`)).toBe(true)
  })

  it('downloads the notes as a Markdown file named after the release', async () => {
    URL.createObjectURL = vi.fn(() => 'blob:release')
    URL.revokeObjectURL = vi.fn()
    let name = ''
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      name = this.download
    })
    open({ [GET]: () => json(200, signed({ name: 'Sprint 4: demo' })) })
    const user = userEvent.setup()

    await user.click(await screen.findByRole('button', { name: 'Download as Markdown' }))

    expect(name).toBe('release-Sprint-4-demo.md')
    expect(vi.mocked(URL.createObjectURL).mock.calls[0][0]).toMatchObject({ type: 'text/markdown' })
  })

  it('cleans file names', () => {
    expect(releaseFileName('v1.2')).toBe('release-v1.2.md')
    expect(releaseFileName('  a / b  ')).toBe('release-a-b.md')
    expect(releaseFileName('!!!')).toBe('release-notes.md')
  })
})
