import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { BASE, json, ORG, page, PROJECT, renderAt, serve } from '../quality/testSupport'
import { ClientDetailPage } from './ClientDetail'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

const CLIENT = '44444444-4444-4444-8444-444444444444'
const CONTACT = '33333333-3333-4333-8333-333333333333'
const TOKEN = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ'

const client = {
  client: {
    id: CLIENT, name: 'Acme', status: 'ACTIVE', notes: null, leadId: null, createdAt: '2026-11-20T10:00:00Z',
    updatedAt: '2026-11-20T10:00:00Z', version: 2,
  },
  contacts: [{ id: CONTACT, clientId: CLIENT, name: 'Asha', email: 'asha@example.test', phone: null, jobTitle: 'CTO', version: 0 }],
  projects: [{ id: PROJECT, name: 'Portal', status: 'ACTIVE' }],
  opportunities: [],
  followUps: [],
}

function renderClient() {
  renderAt(
    <Routes>
      <Route path="/orgs/:orgId/crm/clients/:clientId" element={<ClientDetailPage />} />
    </Routes>,
    `/orgs/${ORG}/crm/clients/${CLIENT}`,
  )
}

describe('clients', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('shows the invite link once and forgets it after closing', async () => {
    const user = userEvent.setup()
    const calls = serve({
      [`GET ${BASE}/clients/${CLIENT}`]: () => json(200, client),
      [`GET ${BASE}/clients/${CLIENT}/portal-access`]: () =>
        json(200, [{ contactId: CONTACT, name: 'Asha', state: 'NONE', inviteId: null, expiresAt: null }]),
      [`GET ${BASE}/projects`]: () => page([]),
      [`POST ${BASE}/contacts/${CONTACT}/portal-invites`]: () =>
        json(201, { inviteId: crypto.randomUUID(), token: TOKEN, expiresAt: '2026-12-08T10:00:00Z' }),
    })
    renderClient()

    const access = await screen.findByRole('region', { name: 'Portal access' })
    await user.click(await within(access).findByRole('button', { name: 'Invite Asha' }))
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByDisplayValue(new RegExp(`/portal/invite#token=${TOKEN}$`))).toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: 'Done' }))
    expect(screen.queryByDisplayValue(new RegExp(TOKEN))).not.toBeInTheDocument()
    expect(screen.queryByText(new RegExp(TOKEN))).not.toBeInTheDocument()
    expect(calls.filter((call) => call.key.startsWith('POST'))).toHaveLength(1)
  })

  it('lists linked projects and contacts', async () => {
    serve({
      [`GET ${BASE}/clients/${CLIENT}`]: () => json(200, client),
      [`GET ${BASE}/clients/${CLIENT}/portal-access`]: () => json(200, []),
      [`GET ${BASE}/projects`]: () => page([]),
    })
    renderClient()

    expect(await screen.findByRole('link', { name: 'Portal' })).toHaveAttribute('href', `/orgs/${ORG}/projects/${PROJECT}`)
    expect(screen.getByText('Asha')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Archive client' })).toBeInTheDocument()
  })
})
