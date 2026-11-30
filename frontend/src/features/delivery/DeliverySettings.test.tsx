import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { components } from '../../api/schema'
import { CurrentOrgContext } from '../organizations/useOrganizations'
import { IntegrationsPage } from './IntegrationsPage'
import { ProjectDeliveryPage } from './ProjectDeliveryPage'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: {
      getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }),
    },
  },
}))

type Role = components['schemas']['Role']

const ORG = '11111111-1111-4111-8111-111111111111'
const PROJECT = '22222222-2222-4222-8222-222222222222'
const BASE = `/organizations/${ORG}`
const REPO = `${BASE}/projects/${PROJECT}/repository`
const JIRA = `${BASE}/projects/${PROJECT}/jira`

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

const unlinked = { configured: true, linked: false, installUrl: 'https://github.com/apps/pb/installations/new' }
const linked = {
  configured: true,
  linked: true,
  owner: 'acme',
  name: 'shop',
  defaultBranch: 'main',
  linkedAt: '2026-11-30T10:00:00Z',
  installUrl: 'https://github.com/apps/pb/installations/new',
}

type Handler = () => Response

function serve(routes: Record<string, Handler> = {}) {
  const calls: { key: string; body: unknown }[] = []
  const all: Record<string, Handler> = {
    [`GET ${BASE}/projects/${PROJECT}`]: () =>
      json(200, { id: PROJECT, organizationId: ORG, name: 'Shop', description: '', status: 'ACTIVE', version: 0 }),
    [`GET ${REPO}`]: () => json(200, unlinked),
    [`GET ${JIRA}`]: () => json(200, { jiraProjectKey: null, connected: true }),
    [`GET ${BASE}/jira-connection`]: () => json(200, { connected: false, configured: true }),
    [`GET ${BASE}/worker-runner`]: () => json(200, { runner: 'docker', configured: true, githubConfigured: true }),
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

function renderWith(role: Role, path: string, element: React.ReactNode, route: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const org = {
    id: ORG,
    name: 'Acme Labs',
    slug: 'acme-labs',
    allowSelfApproval: true,
    role,
    createdBy: ORG,
    createdAt: '2026-11-20T10:00:00Z',
    updatedAt: '2026-11-20T10:00:00Z',
    version: 0,
  }
  render(
    <QueryClientProvider client={client}>
      <CurrentOrgContext.Provider value={org}>
        <MemoryRouter initialEntries={[path]}>
          <Routes>
            <Route path={route} element={element} />
          </Routes>
        </MemoryRouter>
      </CurrentOrgContext.Provider>
    </QueryClientProvider>,
  )
}

const renderProject = (role: Role) =>
  renderWith(role, `/orgs/${ORG}/projects/${PROJECT}/delivery`, <ProjectDeliveryPage />,
    '/orgs/:orgId/projects/:projectId/delivery')

const renderIntegrations = (role: Role) =>
  renderWith(role, `/orgs/${ORG}/integrations`, <IntegrationsPage />, '/orgs/:orgId/integrations')

describe('GitHub and Jira settings', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('links a repository after the app is installed', async () => {
    const calls = serve({ [`PUT ${REPO}`]: () => json(200, linked) })
    renderProject('OWNER')
    const user = userEvent.setup()

    expect(await screen.findByRole('link', { name: 'Install the Project Brain GitHub app' })).toHaveAttribute(
      'href',
      'https://github.com/apps/pb/installations/new',
    )
    await user.type(screen.getByLabelText('Repository owner'), 'acme')
    await user.type(screen.getByLabelText('Repository name'), 'shop')
    await user.type(screen.getByLabelText('Installation id'), '7')
    await user.click(screen.getByRole('button', { name: 'Link repository' }))

    expect(await screen.findByText('acme/shop')).toBeInTheDocument()
    expect(calls.find((call) => call.key === `PUT ${REPO}`)!.body).toEqual({
      owner: 'acme',
      name: 'shop',
      installationId: 7,
    })
  })

  it('rechecks and unlinks a linked repository after confirming', async () => {
    const calls = serve({
      [`GET ${REPO}`]: () => json(200, linked),
      [`POST ${REPO}/recheck`]: () => json(200, { ...linked, defaultBranch: 'trunk' }),
      [`DELETE ${REPO}`]: () => new Response(null, { status: 204 }),
    })
    renderProject('ADMIN')
    const user = userEvent.setup()
    vi.spyOn(window, 'confirm').mockReturnValue(true)

    await user.click(await screen.findByRole('button', { name: 'Re-check' }))
    expect(await screen.findByText('Default branch: trunk')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Unlink' }))

    await waitFor(() => expect(calls.some((call) => call.key === `DELETE ${REPO}`)).toBe(true))
    expect(window.confirm).toHaveBeenCalled()
  })

  it('shows a member the linked repository but no way to change it', async () => {
    serve({ [`GET ${REPO}`]: () => json(200, linked) })
    renderProject('MEMBER')

    expect(await screen.findByText('acme/shop')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Unlink' })).not.toBeInTheDocument()
    expect(screen.queryByLabelText('Repository owner')).not.toBeInTheDocument()
    expect(screen.queryByLabelText('Jira project key')).not.toBeInTheDocument()
  })

  it('says when GitHub is not set up on the server', async () => {
    serve({ [`GET ${REPO}`]: () => json(200, { configured: false, linked: false }) })
    renderProject('OWNER')

    expect(await screen.findByText('GitHub is not set up on this server.')).toBeInTheDocument()
  })

  it('links a Jira project and imports its tickets', async () => {
    const calls = serve({
      [`PUT ${JIRA}`]: () => json(200, { jiraProjectKey: 'SHOP', connected: true }),
      [`POST ${JIRA}/import`]: () => json(200, { created: 1, skipped: 2 }),
    })
    renderProject('OWNER')
    const user = userEvent.setup()

    await user.type(await screen.findByLabelText('Jira project key'), 'SHOP')
    await user.click(screen.getByRole('button', { name: 'Link Jira project' }))
    await user.click(await screen.findByRole('button', { name: 'Import from Jira' }))

    expect(await screen.findByText('Imported 1, skipped 2.')).toBeInTheDocument()
    expect(calls.find((call) => call.key === `PUT ${JIRA}`)!.body).toEqual({ jiraProjectKey: 'SHOP' })
  })

  it('lets only the Owner connect Jira, and never shows the token again', async () => {
    const calls = serve({
      [`PUT ${BASE}/jira-connection`]: () =>
        json(200, { connected: true, configured: true, siteUrl: 'https://acme.atlassian.net', accountEmail: 'bot@a.test' }),
    })
    renderIntegrations('OWNER')
    const user = userEvent.setup()

    const token = await screen.findByLabelText('API token')
    expect(token).toHaveAttribute('type', 'password')
    expect(token).toHaveValue('')
    await user.type(screen.getByLabelText('Jira site'), 'https://acme.atlassian.net')
    await user.type(screen.getByLabelText('Account email'), 'bot@a.test')
    await user.type(token, 'jira-secret')
    await user.click(screen.getByRole('button', { name: 'Connect Jira' }))

    expect(await screen.findByText('Connected to https://acme.atlassian.net as bot@a.test.')).toBeInTheDocument()
    expect(calls.find((call) => call.key === `PUT ${BASE}/jira-connection`)!.body).toEqual({
      siteUrl: 'https://acme.atlassian.net',
      accountEmail: 'bot@a.test',
      apiToken: 'jira-secret',
    })
    expect(screen.getByText('Coding agents run in local Docker containers.')).toBeInTheDocument()
  })

  it('shows an Admin the Jira status without the form', async () => {
    serve()
    renderIntegrations('ADMIN')

    expect(await screen.findByText('Jira is not connected.')).toBeInTheDocument()
    expect(screen.queryByLabelText('API token')).not.toBeInTheDocument()
  })
})
