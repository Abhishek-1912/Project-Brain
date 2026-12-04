import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { BASE, json, ORG, page, PROJECT, renderAt, serve } from '../quality/testSupport'
import { BlueprintPrint } from './BlueprintPrint'
import { SrsPrint } from './SrsPrint'
import { srsMarkdown } from './srsContent'

vi.mock('../../auth/supabase', () => ({
  supabase: {
    auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) },
  },
}))

const DOC = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'
const VERSION = 'eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee'

const item = (code: string, overrides: Record<string, unknown> = {}) => ({
  id: crypto.randomUUID(), documentId: DOC, code, title: `Title ${code}`, description: `Description ${code}`,
  category: 'FUNCTIONAL', module: 'Booking', priority: 'HIGH', section: '2. Booking', sourceText: 'quote',
  lineRefs: [4, 5], status: 'EXTRACTED', question: null, edited: false, updatedAt: '2026-12-01T10:00:00Z', version: 0,
  ...overrides,
})

const story = (title: string, codes: string[], status = 'APPROVED') => ({
  id: crypto.randomUUID(), documentId: DOC, analysisId: crypto.randomUUID(), title, asA: 'diner', iWant: 'to book',
  soThat: 'I get a seat', acceptanceCriteria: ['Booking is saved'], priority: 'HIGH', jobRoleId: null,
  sourceQuotes: [], status, taskId: null, generatedBy: null, createdAt: '2026-12-01T10:00:00Z',
  updatedAt: '2026-12-01T10:00:00Z', version: 0, canReview: false, requirementCodes: codes,
})

const items = [
  item('REQ-001'),
  item('REQ-002', { module: 'Payments', title: 'Pay by card' }),
  item('REQ-003', { category: 'NON_FUNCTIONAL', title: 'Pages load in 2 seconds' }),
  item('REQ-004', { status: 'NEEDS_CLARIFICATION', question: 'Which cards?' }),
  item('REQ-005', { status: 'DISMISSED', title: 'Old idea' }),
]
const stories = [story('Book a table', ['REQ-001']), story('Rejected story', ['REQ-002'], 'REJECTED')]

function srsRoutes() {
  return serve({
    [`GET ${BASE}/requirements/${DOC}`]: () =>
      json(200, { id: DOC, organizationId: ORG, projectId: PROJECT, name: 'Booking PRD.md', mediaType: 'text/markdown',
        sizeBytes: 10, characters: 10, approverJobRoleId: null, uploadedBy: ORG, createdAt: '2026-12-01T10:00:00Z',
        updatedAt: '2026-12-01T10:00:00Z', version: 0, versionNumber: 2 }),
    [`GET ${BASE}/requirements/${DOC}/inventory`]: () =>
      json(200, { items, unclaimed: [], checkedLines: 10, latestRun: null }),
    [`GET ${BASE}/requirements/${DOC}/stories`]: () => page(stories),
  })
}

describe('SRS', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('groups requirements, lists open questions and traces stories', async () => {
    srsRoutes()
    renderAt(
      <Routes><Route path="/orgs/:orgId/print/requirements/:documentId/srs" element={<SrsPrint />} /></Routes>,
      `/orgs/${ORG}/print/requirements/${DOC}/srs`,
    )
    expect(await screen.findByRole('heading', { name: 'Software Requirements Specification' })).toBeInTheDocument()
    expect(await screen.findByText(/Portal/)).toBeInTheDocument()
    expect(screen.getByText(/Booking PRD.md, version 2/)).toBeInTheDocument()

    const functional = screen.getByRole('region', { name: 'Functional requirements' })
    expect(within(functional).getByRole('heading', { name: 'Booking' })).toBeInTheDocument()
    expect(within(functional).getByRole('heading', { name: 'Payments' })).toBeInTheDocument()
    expect(within(functional).queryByText(/Old idea/)).not.toBeInTheDocument()

    const other = screen.getByRole('region', { name: 'Non-functional and other requirements' })
    expect(within(other).getByText(/Pages load in 2 seconds/)).toBeInTheDocument()

    const questions = screen.getByRole('region', { name: 'Open questions' })
    expect(within(questions).getByText(/Which cards\?/)).toBeInTheDocument()

    const trace = screen.getByRole('region', { name: 'Traceability' })
    const row1 = within(trace).getByRole('row', { name: /REQ-001/ })
    expect(within(row1).getByText('Book a table')).toBeInTheDocument()
    const row2 = within(trace).getByRole('row', { name: /REQ-002/ })
    expect(within(row2).getByText('Not covered')).toBeInTheDocument()

    expect(screen.getByRole('button', { name: 'Print or save as PDF' })).toBeInTheDocument()
  })

  it('downloads the SRS as Markdown', async () => {
    const user = userEvent.setup()
    srsRoutes()
    const created: Blob[] = []
    vi.stubGlobal('URL', Object.assign(URL, {
      createObjectURL: (blob: Blob) => { created.push(blob); return 'blob:srs' },
      revokeObjectURL: () => {},
    }))
    renderAt(
      <Routes><Route path="/orgs/:orgId/print/requirements/:documentId/srs" element={<SrsPrint />} /></Routes>,
      `/orgs/${ORG}/print/requirements/${DOC}/srs`,
    )
    await user.click(await screen.findByRole('button', { name: 'Download Markdown' }))
    expect(created).toHaveLength(1)
  })

  it('writes Markdown that a pipe in a title cannot break', () => {
    const md = srsMarkdown({
      projectName: 'Portal', documentName: 'PRD', documentVersion: 1, date: '2026-12-04',
      items: [item('REQ-001', { title: 'A | B' })] as never, stories: [] as never,
    })
    expect(md).toContain('# Software Requirements Specification')
    expect(md).toContain('A \\| B')
    expect(md).toContain('| REQ-001 |')
  })
})

const architectureVersion = (status: string) => ({
  id: VERSION, projectId: PROJECT, versionNumber: 3, status, basedOnVersionId: null, approverJobRoleId: null,
  overview: {
    summary: 'A booking web app.',
    components: [{ name: 'Web app', responsibility: 'Screens for diners', technology: 'React' }],
    techStack: [{ area: 'Database', choice: 'Postgres', reason: 'Relational data' }],
    decisions: [{ title: 'One app', decision: 'Monolith', reason: 'Small team', alternatives: ['Microservices'] }],
    risks: [{ text: 'Peak traffic on weekends' }],
  },
  dataModel: {
    tables: [{ name: 'bookings', description: 'Table bookings', storyIds: [],
      columns: [{ name: 'id', type: 'uuid', nullable: false, description: 'Key' }],
      relations: [{ column: 'diner_id', referencesTable: 'diners', referencesColumn: 'id' }] }],
  },
  apiDesign: {
    endpoints: [{ method: 'POST', path: '/bookings', summary: 'Book a table', requestFields: [], responseFields: [],
      roles: ['Diner'], storyIds: [] }],
  },
  storyIds: [], stories: [], generatedBy: null, createdAt: '2026-12-01T10:00:00Z', updatedAt: '2026-12-01T10:00:00Z',
  version: 0, canEdit: false, canReview: false,
})

const summary = (status: string) => ({ id: VERSION, versionNumber: 3, status, createdAt: '2026-12-01T10:00:00Z' })

function renderBlueprint() {
  renderAt(
    <Routes><Route path="/orgs/:orgId/print/projects/:projectId/blueprint" element={<BlueprintPrint />} /></Routes>,
    `/orgs/${ORG}/print/projects/${PROJECT}/blueprint`,
  )
}

describe('Blueprint', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('lays out the approved architecture', async () => {
    serve({
      [`GET ${BASE}/projects/${PROJECT}/architecture`]: () =>
        json(200, { current: summary('APPROVED'), draft: null, latestRun: null }),
      [`GET ${BASE}/architecture-versions/${VERSION}`]: () => json(200, architectureVersion('APPROVED')),
    })
    renderBlueprint()
    expect(await screen.findByRole('heading', { name: 'Project Blueprint' })).toBeInTheDocument()
    expect(await screen.findByText('A booking web app.')).toBeInTheDocument()
    expect(screen.getByText(/Architecture version 3, approved/)).toBeInTheDocument()
    expect(within(screen.getByRole('region', { name: 'Components' })).getByText('Web app')).toBeInTheDocument()
    expect(within(screen.getByRole('region', { name: 'Data model' })).getByText(/diner_id references diners.id/))
      .toBeInTheDocument()
    expect(within(screen.getByRole('region', { name: 'API' })).getByText('/bookings')).toBeInTheDocument()
    expect(screen.getByText(/Microservices/)).toBeInTheDocument()
    expect(screen.getByText('Peak traffic on weekends')).toBeInTheDocument()
  })

  it('marks a draft as not approved', async () => {
    serve({
      [`GET ${BASE}/projects/${PROJECT}/architecture`]: () =>
        json(200, { current: null, draft: summary('DRAFT'), latestRun: null }),
      [`GET ${BASE}/architecture-versions/${VERSION}`]: () => json(200, architectureVersion('DRAFT')),
    })
    renderBlueprint()
    expect(await screen.findByText(/Architecture version 3, draft, not approved yet/)).toBeInTheDocument()
  })

  it('says when there is no architecture yet', async () => {
    serve({
      [`GET ${BASE}/projects/${PROJECT}/architecture`]: () => json(200, { current: null, draft: null, latestRun: null }),
    })
    renderBlueprint()
    expect(await screen.findByText(/No architecture yet/)).toBeInTheDocument()
  })
})
