import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AppLayout } from '../../components/AppLayout'
import { ASHA, BASE, json, ORG, renderAt, serve } from '../quality/testSupport'
import { LeadDetailPage } from './LeadDetail'
import { LeadsPage } from './LeadsPage'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

vi.mock('../../auth/AuthProvider', () => ({
  useAuth: () => ({ user: { email: 'person@example.test' }, signOut: async () => {} }),
}))

const LEAD = '55555555-5555-4555-8555-555555555555'

const lead = (overrides: Record<string, unknown> = {}) => ({
  id: LEAD,
  companyName: 'Acme',
  contactName: 'Asha',
  email: 'asha@example.test',
  phone: null,
  source: 'Referral',
  status: 'CONTACTED',
  lostReason: null,
  ownerUserId: null,
  notes: null,
  clientId: null,
  nextFollowUpOn: null,
  createdAt: '2026-11-20T10:00:00Z',
  updatedAt: '2026-11-20T10:00:00Z',
  version: 3,
  ...overrides,
})

const followUp = {
  id: '66666666-6666-4666-8666-666666666666',
  leadId: LEAD,
  clientId: null,
  opportunityId: null,
  kind: 'CALL',
  summary: 'Intro call went well',
  happenedAt: '2026-11-25T10:00:00Z',
  nextFollowUpOn: null,
  createdBy: ASHA,
  createdAt: '2026-11-25T10:00:00Z',
}

const detail = () => json(200, { lead: lead(), opportunities: [], followUps: [followUp] })

function renderLead() {
  renderAt(
    <Routes>
      <Route path="/orgs/:orgId/crm/leads/:leadId" element={<LeadDetailPage />} />
    </Routes>,
    `/orgs/${ORG}/crm/leads/${LEAD}`,
  )
}

describe('leads', () => {
  afterEach(() => vi.unstubAllGlobals())

  it.each([
    ['OWNER', true],
    ['ADMIN', true],
    ['MEMBER', false],
    ['VIEWER', false],
  ] as const)('shows %s the CRM link: %s', async (role, shown) => {
    const organization = {
      id: ORG, name: 'Acme Labs', slug: 'acme-labs', allowSelfApproval: true, role, createdBy: ASHA,
      createdAt: '2026-11-20T10:00:00Z', updatedAt: '2026-11-20T10:00:00Z', version: 0,
    }
    serve({
      [`GET ${BASE}`]: () => json(200, organization),
      [`GET ${BASE}/reviews/mine`]: () => json(200, { items: [], page: 0, size: 1, totalItems: 0 }),
      'GET /organizations': () => json(200, { items: [organization], page: 0, size: 100, totalItems: 1 }),
    })
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <MemoryRouter initialEntries={[`/orgs/${ORG}`]}>
          <Routes>
            <Route path="/orgs/:orgId" element={<AppLayout />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )
    await screen.findByRole('link', { name: 'Access tokens' })
    expect(screen.queryByRole('link', { name: 'CRM' }) !== null).toBe(shown)
  })

  it('marks an overdue follow-up on the leads list', async () => {
    serve({
      [`GET ${BASE}/leads`]: () =>
        json(200, [
          lead({ nextFollowUpOn: '2020-01-01' }),
          lead({ id: crypto.randomUUID(), companyName: 'Globex', nextFollowUpOn: '2099-01-01' }),
        ]),
    })
    renderAt(<LeadsPage />, `/orgs/${ORG}/crm/leads`)

    const rows = await screen.findAllByRole('listitem')
    expect(within(rows[0]).getByText(/Overdue/)).toBeInTheDocument()
    expect(within(rows[1]).queryByText(/Overdue/)).not.toBeInTheDocument()
  })

  it('asks for a reason before marking a lead lost', async () => {
    const user = userEvent.setup()
    const calls = serve({ [`GET ${BASE}/leads/${LEAD}`]: detail })
    renderLead()

    await user.selectOptions(await screen.findByLabelText('Status'), 'LOST')
    await user.click(screen.getByRole('button', { name: 'Save lead' }))
    expect(screen.getByText('Give a reason for losing this lead.')).toBeInTheDocument()
    expect(calls.some((call) => call.key.startsWith('PATCH'))).toBe(false)
  })

  it('offers a new name or the existing client when the name is taken', async () => {
    const user = userEvent.setup()
    serve({
      [`GET ${BASE}/leads/${LEAD}`]: detail,
      [`GET ${BASE}/clients`]: () =>
        json(200, [{ id: crypto.randomUUID(), name: 'Acme', status: 'ACTIVE', contactCount: 1, projectCount: 0, version: 0 }]),
      [`POST ${BASE}/leads/${LEAD}/convert`]: () =>
        json(409, { title: 'Conflict', status: 409, detail: 'A client with this name already exists.', code: 'CLIENT_NAME_TAKEN' }),
    })
    renderLead()

    await user.click(await screen.findByRole('button', { name: 'Convert to client' }))
    await user.click(screen.getByRole('button', { name: 'Create client' }))
    expect(await screen.findByText('A client with this name already exists.')).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: 'Use a different name' })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: 'Add to existing client' })).toBeInTheDocument()
  })

  it('shows follow-ups without edit or delete controls', async () => {
    serve({ [`GET ${BASE}/leads/${LEAD}`]: detail })
    renderLead()

    const log = await screen.findByRole('list', { name: 'Follow-ups' })
    expect(within(log).getByText('Intro call went well')).toBeInTheDocument()
    expect(within(log).queryByRole('button')).not.toBeInTheDocument()
  })
})
