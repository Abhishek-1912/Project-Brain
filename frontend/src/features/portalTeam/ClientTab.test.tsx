import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { MyReviewsPage } from '../reviews/MyReviewsPage'
import { BASE, json, ORG, page, PROJECT, PROJECT_PATH, renderAt, serve } from '../quality/testSupport'
import { ProjectClientPage } from './ProjectClientPage'
import { ReleaseClientCard } from './ReleaseClientCard'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

const STORY = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'
const RELEASE = '99999999-9999-4999-8999-999999999999'

const version = (number: number, status: string, overrides: Record<string, unknown> = {}) => ({
  id: crypto.randomUUID(),
  number,
  summary: `Summary ${number}`,
  stories: [{ id: STORY, title: 'Book a table', acceptanceCriteria: [] }],
  status,
  sentAt: '2026-11-28T10:00:00Z',
  decidedByName: status === 'APPROVED' ? 'Asha' : null,
  decidedAt: status === 'APPROVED' ? '2026-11-29T10:00:00Z' : null,
  decisionComment: null,
  ...overrides,
})

function clientTab(versions: unknown[], hasPortalAccess: boolean) {
  return serve({
    [`GET ${PROJECT_PATH}/client`]: () => json(200, { id: crypto.randomUUID(), name: 'Acme' }),
    [`GET ${PROJECT_PATH}/scope-versions`]: () => json(200, { versions, hasPortalAccess }),
    [`GET ${PROJECT_PATH}/scope-versions/stories`]: () =>
      json(200, [
        { id: STORY, title: 'Book a table', priority: 'HIGH', status: 'APPROVED' },
        { id: crypto.randomUUID(), title: 'Pay online', priority: 'MEDIUM', status: 'CONVERTED' },
      ]),
  })
}

function renderTab() {
  renderAt(
    <Routes>
      <Route path="/orgs/:orgId/projects/:projectId/client" element={<ProjectClientPage />} />
    </Routes>,
    `/orgs/${ORG}/projects/${PROJECT}/client`,
  )
}

const release = (status: 'DRAFT' | 'SIGNED_OFF') => ({
  id: RELEASE, projectId: PROJECT, name: 'v1', status, notes: 'Notes', createdBy: ORG, createdAt: '2026-11-20T10:00:00Z',
  signedOffAt: status === 'SIGNED_OFF' ? '2026-11-21T10:00:00Z' : null, signedOffBy: null, gitTag: null, tagSha: null,
  githubReleaseUrl: null, githubError: null, version: 1, items: [],
})

describe('client work', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('needs a summary and at least one story before sending', async () => {
    const user = userEvent.setup()
    clientTab([], true)
    renderTab()

    await user.click(await screen.findByRole('button', { name: 'New scope version' }))
    const send = screen.getByRole('button', { name: 'Send to client' })
    expect(screen.getByRole('checkbox', { name: /Book a table/ })).toBeChecked()
    expect(send).toBeDisabled()
    await user.type(screen.getByLabelText('Summary'), 'Phase one: bookings')
    expect(send).toBeEnabled()
    for (const box of screen.getAllByRole('checkbox')) await user.click(box)
    expect(send).toBeDisabled()
  })

  it('warns when nobody at the client can see it yet', async () => {
    const user = userEvent.setup()
    clientTab([], false)
    renderTab()
    await user.click(await screen.findByRole('button', { name: 'New scope version' }))
    expect(screen.getByText(/Nobody at the client can see it yet/)).toBeInTheDocument()
  })

  it('marks the latest approved version as the agreed scope', async () => {
    clientTab([version(3, 'SENT'), version(2, 'APPROVED'), version(1, 'APPROVED')], true)
    renderTab()
    const history = await screen.findByRole('list', { name: 'Scope versions' })
    const rows = within(history).getAllByRole('listitem')
    expect(within(rows[1]).getByText('Agreed scope')).toBeInTheDocument()
    expect(within(rows[2]).queryByText('Agreed scope')).not.toBeInTheDocument()
    expect(within(rows[0]).getByRole('button', { name: 'Withdraw' })).toBeInTheDocument()
  })

  it.each([
    ['OWNER', 'SIGNED_OFF', true],
    ['ADMIN', 'SIGNED_OFF', false],
    ['OWNER', 'DRAFT', false],
  ] as const)('shows %s Send to client on a %s release: %s', async (role, status, shown) => {
    serve({
      [`GET ${BASE}/releases/${RELEASE}/client-acceptance`]: () => new Response(null, { status: 204 }),
      [`GET ${PROJECT_PATH}/client`]: () => json(200, { id: crypto.randomUUID(), name: 'Acme' }),
    })
    renderAt(<ReleaseClientCard release={release(status)} />, `/orgs/${ORG}`, role)
    await screen.findByText(/Not sent to Acme yet|Sign off the release/)
    expect(screen.queryByRole('button', { name: 'Send to client' }) !== null).toBe(shown)
  })

  it.each([
    ['OWNER', true],
    ['MEMBER', false],
  ] as const)('lists client decisions on My reviews for %s: %s', async (role, shown) => {
    const calls = serve({
      [`GET ${BASE}/reviews/mine`]: () => page([]),
      [`GET ${BASE}/reviews/testing`]: () => page([]),
      [`GET ${BASE}/client-decisions`]: () =>
        json(200, [{ type: 'RELEASE_PROBLEM', projectId: PROJECT, projectName: 'Portal', clientName: 'Acme',
          title: 'v1', decidedAt: '2026-11-30T10:00:00Z' }]),
    })
    renderAt(<MyReviewsPage />, `/orgs/${ORG}/reviews`, role)
    await screen.findByText('Waiting for my review')
    if (shown) {
      const section = await screen.findByRole('region', { name: 'Client decisions' })
      expect(within(section).getByRole('link', { name: /v1/ })).toHaveAttribute('href', `/orgs/${ORG}/projects/${PROJECT}/client`)
    }
    else {
      expect(screen.queryByRole('region', { name: 'Client decisions' })).not.toBeInTheDocument()
      expect(calls.some((call) => call.key.endsWith('/client-decisions'))).toBe(false)
    }
  })
})
