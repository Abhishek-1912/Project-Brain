import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, useLocation } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AppRoutes } from '../../AppRoutes'
import { AuthProvider } from '../../auth/AuthProvider'

const auth = vi.hoisted(() => ({
  getSession: vi.fn(),
  onAuthStateChange: vi.fn(),
  refreshSession: vi.fn(),
  signOut: vi.fn(),
}))

vi.mock('../../auth/supabase', () => ({ supabase: { auth }, usePasswordRecovery: () => false }))

const ORG = '11111111-1111-4111-8111-111111111111'
const ACME = '44444444-4444-4444-8444-444444444444'
const GLOBEX = '44444444-4444-4444-8444-555555555555'
const PROJECT = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
const SCOPE = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'
const RELEASE = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
const TOKEN = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ'

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
const page = (items: unknown[]) => () => json(200, { items, page: 0, size: 100, totalItems: items.length })

const organization = {
  id: ORG, name: 'Acme Labs', slug: 'acme-labs', allowSelfApproval: true, role: 'OWNER',
  createdBy: '99999999-9999-4999-8999-999999999999', createdAt: '2026-11-22T10:00:00Z',
  updatedAt: '2026-11-22T10:00:00Z', version: 0,
}
const acme = { clientId: ACME, clientName: 'Acme', organizationName: 'Studio' }
const globex = { clientId: GLOBEX, clientName: 'Globex', organizationName: 'Studio' }

const projectDetail = (overrides: Record<string, unknown> = {}) => ({
  project: { projectId: PROJECT, name: 'Booking app', status: 'ACTIVE', storiesTotal: 4, storiesDone: 1 },
  scopeVersions: [
    {
      id: SCOPE, number: 2, summary: 'Phase one: bookings', status: 'SENT', sentAt: '2026-11-28T10:00:00Z',
      decidedByName: null, decidedAt: null, decisionComment: null,
      stories: [{ id: crypto.randomUUID(), title: 'Book a table', asA: 'diner', iWant: 'to book', soThat: 'I get a seat',
        acceptanceCriteria: ['Booking is saved'], priority: 'HIGH' }],
    },
  ],
  releases: [
    { id: RELEASE, releaseName: 'v1', releaseNotes: 'First release', signedOffAt: '2026-11-29T10:00:00Z', status: 'PENDING',
      sentAt: '2026-11-29T11:00:00Z', decidedByName: null, decidedAt: null, decisionComment: null },
  ],
  ...overrides,
})

type Handler = (request: Request) => Response | Promise<Response>

function serve(routes: Record<string, Handler>) {
  const calls: { key: string; url: string; body: unknown }[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn(async (request: Request) => {
      const { pathname } = new URL(request.url)
      const key = `${request.method} ${pathname.replace('/api/v1', '')}`
      const text = await request.clone().text()
      calls.push({ key, url: request.url, body: text ? JSON.parse(text) : undefined })
      const handler = routes[key]
      return handler ? handler(request) : json(404, { title: 'Not Found', status: 404, detail: 'Not found.' })
    }),
  )
  return calls
}

function CurrentPath() {
  return <output data-testid="path">{useLocation().pathname + useLocation().hash}</output>
}

function renderAt(path: string) {
  render(
    <AuthProvider>
      <MemoryRouter initialEntries={[path]}>
        <AppRoutes />
        <CurrentPath />
      </MemoryRouter>
    </AuthProvider>,
  )
}

const expectPath = (path: string) => waitFor(() => expect(screen.getByTestId('path')).toHaveTextContent(path))

describe('client portal', () => {
  beforeEach(() => {
    auth.getSession.mockResolvedValue({
      data: { session: { access_token: 'token', user: { id: 'user-a', email: 'asha@example.test' } } },
      error: null,
    })
    auth.onAuthStateChange.mockReturnValue({ data: { subscription: { unsubscribe: vi.fn() } } })
  })

  afterEach(() => {
    vi.unstubAllGlobals()
    auth.onAuthStateChange.mockReset()
    sessionStorage.clear()
  })

  it('sends a person with only portal access to their client', async () => {
    serve({
      'GET /organizations': page([]),
      'GET /portal/clients': () => json(200, [acme]),
      [`GET /portal/clients/${ACME}/projects`]: () => json(200, [projectDetail().project]),
    })
    renderAt('/')
    await expectPath(`/portal/clients/${ACME}`)
    expect(await screen.findByRole('link', { name: /Booking app/ })).toBeInTheDocument()
    expect(screen.getByRole('progressbar', { name: 'Booking app progress' })).toHaveAttribute('aria-valuenow', '1')
  })

  it('keeps a team member in the app, with a link to the portal', async () => {
    serve({
      'GET /organizations': page([organization]),
      [`GET /organizations/${ORG}`]: () => json(200, organization),
      'GET /portal/clients': () => json(200, [acme]),
    })
    renderAt('/')
    await expectPath(`/orgs/${ORG}`)
    expect(await screen.findByRole('link', { name: 'Client portal' })).toHaveAttribute('href', '/portal')
  })

  it('lets a contact of two clients switch between them', async () => {
    const user = userEvent.setup()
    serve({
      'GET /portal/clients': () => json(200, [acme, globex]),
      [`GET /portal/clients/${ACME}/projects`]: () => json(200, []),
      [`GET /portal/clients/${GLOBEX}/projects`]: () => json(200, []),
    })
    renderAt(`/portal/clients/${ACME}`)
    await user.selectOptions(await screen.findByLabelText('Client'), GLOBEX)
    await expectPath(`/portal/clients/${GLOBEX}`)
  })

  it('needs a comment to ask for changes and reloads on a conflict', async () => {
    const user = userEvent.setup()
    let loads = 0
    const calls = serve({
      'GET /portal/clients': () => json(200, [acme]),
      [`GET /portal/clients/${ACME}/projects/${PROJECT}`]: () => {
        loads += 1
        return json(200, projectDetail())
      },
      [`POST /portal/clients/${ACME}/scope-versions/${SCOPE}/decision`]: () =>
        json(409, { title: 'Conflict', status: 409, detail: 'This scope changed. Reload to see the latest version.' }),
    })
    renderAt(`/portal/clients/${ACME}/projects/${PROJECT}`)

    const scope = await screen.findByRole('region', { name: 'Scope waiting for you' })
    expect(within(scope).getByText('Booking is saved')).toBeInTheDocument()
    await user.click(within(scope).getByRole('button', { name: 'Ask for changes' }))
    expect(within(scope).getByRole('button', { name: 'Send' })).toBeDisabled()
    await user.type(within(scope).getByLabelText('What needs to change?'), 'Add a waitlist')
    await user.click(within(scope).getByRole('button', { name: 'Send' }))

    expect(await screen.findByText('This scope changed. Reload to see the latest version.')).toBeInTheDocument()
    const decision = calls.find((call) => call.key.endsWith('/decision'))
    expect(decision?.body).toEqual({ decision: 'REQUEST_CHANGES', number: 2, comment: 'Add a waitlist' })
    await waitFor(() => expect(loads).toBeGreaterThan(1))
  })

  it('starts a fresh decision when a new scope version replaces the open one', async () => {
    const user = userEvent.setup()
    let loads = 0
    serve({
      'GET /portal/clients': () => json(200, [acme]),
      [`GET /portal/clients/${ACME}/projects/${PROJECT}`]: () => {
        loads += 1
        if (loads === 1) return json(200, projectDetail())
        const next = projectDetail().scopeVersions[0]
        return json(200, projectDetail({ scopeVersions: [{ ...next, id: crypto.randomUUID(), number: 3, summary: 'Phase two' }] }))
      },
      [`POST /portal/clients/${ACME}/scope-versions/${SCOPE}/decision`]: () =>
        json(409, { title: 'Conflict', status: 409, detail: 'This scope changed. Reload to see the latest version.' }),
    })
    renderAt(`/portal/clients/${ACME}/projects/${PROJECT}`)

    const scope = await screen.findByRole('region', { name: 'Scope waiting for you' })
    await user.click(within(scope).getByRole('button', { name: 'Ask for changes' }))
    await user.type(within(scope).getByLabelText('What needs to change?'), 'Comment about the old version')
    await user.click(within(scope).getByRole('button', { name: 'Send' }))

    expect(await screen.findByText('Phase two')).toBeInTheDocument()
    const fresh = screen.getByRole('region', { name: 'Scope waiting for you' })
    expect(within(fresh).queryByLabelText('What needs to change?')).not.toBeInTheDocument()
    expect(within(fresh).getByRole('button', { name: 'Approve scope' })).toBeInTheDocument()
  })

  it('needs a comment to report a problem with a release', async () => {
    const user = userEvent.setup()
    serve({
      'GET /portal/clients': () => json(200, [acme]),
      [`GET /portal/clients/${ACME}/projects/${PROJECT}`]: () => json(200, projectDetail()),
    })
    renderAt(`/portal/clients/${ACME}/projects/${PROJECT}`)
    const releases = await screen.findByRole('region', { name: 'Releases waiting for you' })
    expect(within(releases).getByText('First release')).toBeInTheDocument()
    await user.click(within(releases).getByRole('button', { name: 'Report a problem' }))
    expect(within(releases).getByRole('button', { name: 'Send' })).toBeDisabled()
    expect(within(releases).getByRole('button', { name: 'Accept' })).toBeInTheDocument()
  })

  it('accepts an invite and keeps the token out of the address', async () => {
    const user = userEvent.setup()
    const calls = serve({
      'POST /portal/invites/accept': () => json(200, { clientId: ACME }),
      'GET /portal/clients': () => json(200, [acme]),
      [`GET /portal/clients/${ACME}/projects`]: () => json(200, []),
    })
    renderAt(`/portal/invite#token=${TOKEN}`)
    await expectPath('/portal/invite')
    expect(screen.getByTestId('path')).not.toHaveTextContent(TOKEN)
    await user.click(await screen.findByRole('button', { name: 'Accept invite' }))
    await expectPath(`/portal/clients/${ACME}`)
    const accept = calls.find((call) => call.key === 'POST /portal/invites/accept')!
    expect(accept.body).toEqual({ token: TOKEN })
    expect(accept.url).not.toContain(TOKEN)
  })
})
