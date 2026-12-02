import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { CoveragePanel } from './CoveragePanel'

vi.mock('../../auth/supabase', () => ({
  supabase: { auth: { getSession: async () => ({ data: { session: { access_token: 'test-token' } }, error: null }) } },
}))

const report = {
  total: 3,
  full: 1,
  partial: 0,
  uncovered: 1,
  unresolved: 0,
  constraints: 1,
  requirements: [
    { code: 'REQ-001', title: 'Admin login', status: 'FULL', storyIds: [] },
    { code: 'REQ-002', title: 'Contact form', status: 'UNCOVERED', storyIds: [] },
    { code: 'REQ-003', title: 'Spring Boot', status: 'CONSTRAINT', storyIds: [] },
  ],
  issues: [],
}

describe('coverage', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('counts covered requirements and names the ones without a story', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify(report), { headers: { 'Content-Type': 'application/json' } })),
    )

    render(
      <QueryClientProvider client={new QueryClient()}>
        <CoveragePanel orgId="o" documentId="d" />
      </QueryClientProvider>,
    )

    expect(await screen.findByText(/1 of 2 requirements covered/)).toBeInTheDocument()
    expect(screen.getByText(/Contact form/)).toBeInTheDocument()
    expect(screen.queryByText(/Spring Boot/)).not.toBeInTheDocument()
  })
})
