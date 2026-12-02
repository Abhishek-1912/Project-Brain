import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { RequirementInventory } from './RequirementInventory'

vi.mock('../../auth/supabase', () => ({
  supabase: { auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) } },
}))

const ORG = '11111111-1111-4111-8111-111111111111'
const DOC = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'

const item = {
  id: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
  documentId: DOC,
  code: 'REQ-001',
  title: 'Admin login',
  description: 'Admins sign in with JWT.',
  category: 'AUTH',
  module: 'Authentication',
  priority: 'HIGH',
  section: 'Backend',
  sourceText: '- POST /auth/login',
  lineRefs: [2],
  status: 'EXTRACTED',
  question: null,
  edited: false,
  updatedAt: '2026-12-02T10:00:00Z',
  version: 0,
}

const full = {
  items: [item],
  unclaimed: [{ number: 3, text: '- Contact form', section: 'Backend' }],
  checkedLines: 2,
  extractedAt: '2026-12-02T10:00:00Z',
  latestRun: null,
}

function serve(inventory: unknown, reused = false) {
  const calls: { key: string; body: string }[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn(async (request: Request) => {
      const path = new URL(request.url).pathname.replace('/api/v1', '')
      calls.push({ key: `${request.method} ${path}`, body: await request.clone().text() })
      const body = request.method === 'GET' ? inventory : request.method === 'POST' ? { runId: DOC, reused } : item
      return new Response(JSON.stringify(body), {
        status: request.method === 'POST' ? 202 : 200,
        headers: { 'Content-Type': 'application/json' },
      })
    }),
  )
  return calls
}

function show(canEdit = true) {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RequirementInventory orgId={ORG} documentId={DOC} canRun={canEdit} canEdit={canEdit} />
    </QueryClientProvider>,
  )
}

describe('requirement inventory', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('lists requirements with their source and the lines nothing claims', async () => {
    const user = userEvent.setup()
    serve(full)
    show()

    expect(await screen.findByText('REQ-001')).toBeInTheDocument()
    expect(screen.getByText(/1 requirements · 0 need clarification · 1 of 2 lines to check not claimed/)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Admin login' }))
    expect(screen.getByText('- POST /auth/login')).toBeInTheDocument()
    expect(screen.getByText('- Contact form')).toBeInTheDocument()
  })

  it('accounts for every line and keeps a requirement that was not found again', async () => {
    const user = userEvent.setup()
    serve({
      ...full,
      items: [
        {
          ...item,
          notFound: true,
          sourceState: 'NOT_IN_LATEST',
          history: [{ at: item.updatedAt, runId: DOC, before: { title: 'Admin sign in', description: 'Old.' } }],
        },
      ],
      lineCounts: {
        total: 5, toCheck: 2, inRequirements: 1, headings: 2, leadIns: 1, dividers: 0, toReview: 1, everyLine: true,
      },
    })
    show()

    expect(await screen.findByText(/All 5 lines: 1 in requirements · 2 headings · 1 list introductions/)).toBeInTheDocument()
    expect(screen.getByText('Not complete: 1 line still needs review.')).toBeInTheDocument()
    expect(screen.getByText('Still in the document, not in the latest extraction')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Admin login' }))
    expect(screen.getByText('Admin sign in: Old.')).toBeInTheDocument()
  })

  it('shows verified coverage and applies a repair only when confirmed', async () => {
    const user = userEvent.setup()
    const calls = serve({
      ...full,
      items: [{ ...item, sourceState: 'NEEDS_REVIEW' }],
      coverage: { statements: 116, verified: 89, toValidate: 1 },
      repairs: [
        { itemId: item.id, code: 'REQ-001', kind: 'USE_LINE', version: 0, message: 'REQ-001 quotes another line.' },
      ],
    })
    show()

    expect(await screen.findByText(/Verified source coverage: 89 of 116 statements/)).toHaveTextContent('(76%)')
    expect(screen.getByText('Source needs review')).toBeInTheDocument()
    expect(calls.some((call) => call.key.startsWith('POST'))).toBe(false)
    await user.click(screen.getByRole('button', { name: 'Use the suggested line: REQ-001' }))

    await waitFor(() =>
      expect(calls.map((call) => call.key)).toContain(`POST /organizations/${ORG}/requirement-items/${item.id}/repair`),
    )
    expect(calls.find((call) => call.key.endsWith('/repair'))!.body).toBe('{"kind":"USE_LINE","version":0}')
  })

  it('expands every requirement at once and collapses them again', async () => {
    const user = userEvent.setup()
    const second = { ...item, id: DOC, code: 'REQ-002', title: 'Contact form', sourceText: '- Contact form page' }
    serve({ ...full, items: [item, second] })
    show()

    await user.click(await screen.findByRole('button', { name: 'Expand all' }))
    expect(screen.getByText('- POST /auth/login')).toBeInTheDocument()
    expect(screen.getByText('- Contact form page')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Admin login' }))
    expect(screen.queryByText('- POST /auth/login')).not.toBeInTheDocument()
    expect(screen.getByText('- Contact form page')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Expand all' }))
    await user.click(screen.getByRole('button', { name: 'Collapse all' }))
    expect(screen.queryByText('- Contact form page')).not.toBeInTheDocument()
  })

  it('starts an extraction and dismisses a requirement', async () => {
    const user = userEvent.setup()
    const calls = serve(full)
    show()

    await user.click(await screen.findByRole('button', { name: 'Dismiss REQ-001' }))
    await waitFor(() => expect(calls.some((call) => call.key.startsWith('PATCH'))).toBe(true))
    expect(calls.find((call) => call.key.startsWith('PATCH'))!.body).toContain('"status":"DISMISSED"')
    await user.click(screen.getByRole('button', { name: 'Extract again' }))
    await waitFor(() =>
      expect(calls.map((call) => call.key)).toContain(`POST /organizations/${ORG}/requirements/${DOC}/inventory/extract`),
    )
  })

  it('says unchanged requirements were reused and offers a fresh extraction', async () => {
    const user = userEvent.setup()
    const calls = serve(full, true)
    show()

    await user.click(await screen.findByRole('button', { name: 'Extract again' }))
    expect(await screen.findByText(/Existing requirements reused/)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Re-extract from scratch' }))
    await user.click(screen.getByRole('button', { name: 'Run again' }))

    await waitFor(() => expect(calls.filter((call) => call.key.startsWith('POST'))).toHaveLength(2))
  })

  it('shows progress and offers no actions to a viewer', async () => {
    serve({ ...full, latestRun: { status: 'RUNNING', currentStep: 'PART_2_OF_5', errorCode: null } })
    show(false)

    expect(await screen.findByText('Reading part 2 of 5')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Dismiss|Extract/ })).not.toBeInTheDocument()
  })
})
