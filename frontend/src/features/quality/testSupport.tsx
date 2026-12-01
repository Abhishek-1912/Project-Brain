import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import type { ReactNode } from 'react'
import { MemoryRouter } from 'react-router-dom'
import { vi } from 'vitest'
import type { components } from '../../api/schema'
import { CurrentOrgContext } from '../organizations/useOrganizations'

/** Shared by the Phase 8 screen tests: ids, sample records, a fake server and a render helper. */
export const ORG = '11111111-1111-4111-8111-111111111111'
export const PROJECT = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
export const TASK = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
export const DEFECT = 'cccccccc-cccc-4ccc-8ccc-ddddddddddd1'
export const ASHA = 'dddddddd-dddd-4ddd-8ddd-dddddddddddd'
export const BACKEND = '77777777-7777-4777-8777-777777777777'
export const BASE = `/organizations/${ORG}`
export const PROJECT_PATH = `${BASE}/projects/${PROJECT}`

export const task = (overrides: Partial<components['schemas']['Task']> = {}): components['schemas']['Task'] => ({
  id: TASK,
  organizationId: ORG,
  projectId: PROJECT,
  title: 'Add invite API',
  description: null,
  status: 'DONE',
  priority: 'MEDIUM',
  assigneeId: null,
  dueDate: null,
  responsibleJobRoleId: BACKEND,
  createdBy: ASHA,
  createdAt: '2026-11-20T10:00:00Z',
  updatedAt: '2026-11-21T10:00:00Z',
  version: 4,
  type: 'TASK',
  testingMode: 'DEFAULT',
  severity: null,
  stepsToReproduce: null,
  expectedResult: null,
  actualResult: null,
  defectOfTaskId: null,
  foundInReleaseId: null,
  ...overrides,
})

export const defect = (overrides: Partial<components['schemas']['Task']> = {}) =>
  task({ id: DEFECT, title: 'Invite fails', type: 'DEFECT', severity: 'HIGH', status: 'BACKLOG', ...overrides })

export const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

export const page = (items: unknown[]) => json(200, { items, page: 0, size: 100, totalItems: items.length })

export type Handler = () => Response

/** Answers the common project routes; anything unlisted is a 404. Each call keeps its query and body. */
export function serve(routes: Record<string, Handler>) {
  const calls: { key: string; query: string; body: unknown }[] = []
  const all: Record<string, Handler> = {
    [`GET ${PROJECT_PATH}`]: () =>
      json(200, {
        id: PROJECT, organizationId: ORG, name: 'Portal', description: null, status: 'ACTIVE', createdBy: ASHA,
        createdAt: '2026-11-20T10:00:00Z', updatedAt: '2026-11-21T10:00:00Z', version: 1,
        testingRequiredForCode: true,
      }),
    [`GET ${BASE}/members`]: () => page([]),
    [`GET ${BASE}/job-roles`]: () =>
      page([{ id: BACKEND, organizationId: ORG, name: 'Backend', active: true, version: 0,
        createdAt: '2026-11-20T10:00:00Z', updatedAt: '2026-11-20T10:00:00Z' }]),
    ...routes,
  }
  vi.stubGlobal(
    'fetch',
    vi.fn(async (request: Request) => {
      const { pathname, search } = new URL(request.url)
      const key = `${request.method} ${pathname.replace('/api/v1', '')}`
      const text = await request.clone().text()
      calls.push({ key, query: search, body: text ? JSON.parse(text) : undefined })
      const handler = all[key]
      return handler ? handler() : json(404, { title: 'Not Found', status: 404 })
    }),
  )
  return calls
}

export function renderAt(node: ReactNode, path: string, role: components['schemas']['Role'] = 'OWNER') {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const org = {
    id: ORG, name: 'Acme Labs', slug: 'acme-labs', allowSelfApproval: true, role, createdBy: ASHA,
    createdAt: '2026-11-20T10:00:00Z', updatedAt: '2026-11-20T10:00:00Z', version: 0,
  }
  render(
    <QueryClientProvider client={client}>
      <CurrentOrgContext.Provider value={org}>
        <MemoryRouter initialEntries={[path]}>{node}</MemoryRouter>
      </CurrentOrgContext.Provider>
    </QueryClientProvider>,
  )
}
