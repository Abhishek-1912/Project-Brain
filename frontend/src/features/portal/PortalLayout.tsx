import { Navigate, Outlet, useNavigate, useParams } from 'react-router-dom'
import { useAuth } from '../../auth/AuthProvider'
import { EmptyState } from '../../components/EmptyState'
import { LoadingState } from '../../components/LoadingState'
import { usePortalClients } from './usePortal'

/** The portal's own plain frame: no team navigation, a client switcher, and sign out. */
export function PortalLayout() {
  const { user, signOut } = useAuth()
  const { clientId } = useParams()
  const navigate = useNavigate()
  const clients = usePortalClients()
  const list = clients.data ?? []

  return (
    <div className="min-h-svh bg-surface-dim">
      <header className="flex flex-wrap items-center justify-between gap-3 border-b border-border bg-surface-low px-4 py-3 md:px-10">
        <p className="text-sm font-semibold text-primary">Project Brain client portal</p>
        <div className="flex flex-wrap items-center gap-4 text-sm">
          {list.length > 1 && (
            <label className="flex items-center gap-2">
              Client
              <select className="rounded-md border border-border bg-surface-low px-2 py-1" value={clientId ?? ''}
                onChange={(e) => navigate(`/portal/clients/${e.target.value}`)}>
                {list.map((c) => (
                  <option key={c.clientId} value={c.clientId}>{c.clientName}</option>
                ))}
              </select>
            </label>
          )}
          <span className="text-text-meta">{user?.email}</span>
          <button type="button" className="text-text-secondary hover:text-text-primary" onClick={() => void signOut()}>
            Sign out
          </button>
        </div>
      </header>
      <main className="mx-auto max-w-4xl px-4 py-8 md:px-10">
        {clients.isPending ? <LoadingState label="Loading" /> : <Outlet />}
      </main>
    </div>
  )
}

/** /portal: opens the person's first client, or says they have none. */
export function PortalHome() {
  const clients = usePortalClients()
  if (clients.isPending) return <LoadingState label="Loading" />
  const first = clients.data?.[0]
  if (first) return <Navigate to={`/portal/clients/${first.clientId}`} replace />
  return (
    <EmptyState
      title="No client access"
      description="Your account is not linked to a client. Ask the team that works with you for a new invite."
    />
  )
}
