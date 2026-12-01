import { useEffect, useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import { api, ApiError } from '../../api/client'
import { useAuth } from '../../auth/AuthProvider'
import { ErrorState } from '../../components/ErrorState'
import { LoadingState } from '../../components/LoadingState'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { tokenFromHash } from '../team/pendingInvite'
import { clearPendingPortalInvite, readPendingPortalInvite, savePendingPortalInvite } from './pendingPortalInvite'

/** Accepts a portal invite. The token comes from the link's fragment and is removed from the address at once. */
export function PortalInviteAccept() {
  const location = useLocation()
  const navigate = useNavigate()
  const { user, loading, signOut } = useAuth()
  const [token] = useState(() => {
    const fromLink = tokenFromHash(location.hash)
    if (fromLink) savePendingPortalInvite(fromLink)
    return fromLink ?? readPendingPortalInvite()
  })
  const [accepting, setAccepting] = useState(false)
  const [rejected, setRejected] = useState(false)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (location.hash) {
      navigate({ pathname: location.pathname, search: location.search, hash: '' }, { replace: true, state: location.state })
    }
  }, [location, navigate])

  async function accept() {
    if (!token) return
    setError(null)
    setAccepting(true)
    try {
      const { data } = await api.POST('/portal/invites/accept', { body: { token } })
      clearPendingPortalInvite()
      navigate(`/portal/clients/${data!.clientId}`, { replace: true })
    } catch (caught) {
      setAccepting(false)
      if (caught instanceof ApiError && caught.status === 404) setRejected(true)
      else setError('The invite wasn’t accepted. Check your connection and try again.')
    }
  }

  if (loading) return <LoadingState label="Loading invite" />
  if (!token || rejected) {
    return (
      <ErrorState
        title="This invite isn’t valid"
        description={
          user
            ? `You’re signed in as ${user.email}. The invite must be for this email, and it may have expired or been used. Ask for a new one.`
            : 'The link is incomplete. Ask for a new invite.'
        }
        action={user ? <button type="button" className={quietButton} onClick={() => void signOut()}>Use a different account</button> : undefined}
      />
    )
  }

  return (
    <main className="mx-auto flex min-h-svh w-full max-w-md flex-col justify-center px-4 py-10">
      <p className="mb-8 text-sm font-semibold text-primary">Project Brain client portal</p>
      <h1 className="text-3xl font-semibold tracking-tight text-text-primary">You’ve been invited</h1>
      {user ? (
        <>
          <p className="mt-2 text-sm leading-6">You’ll see your projects as {user.email}. The invite must be for this email.</p>
          {error && <p role="alert" className="mt-4 text-sm text-error-text">{error}</p>}
          <button type="button" disabled={accepting} className={`${primaryButton} mt-6`} onClick={() => void accept()}>
            Accept invite
          </button>
          <button type="button" className={`${quietButton} mt-4`} onClick={() => void signOut()}>
            Use a different account
          </button>
        </>
      ) : (
        <>
          <p className="mt-2 text-sm leading-6">
            Sign in or create an account with the email that was invited. If you confirm a new account by email, open
            this invite link again afterward.
          </p>
          <div className="mt-6 flex flex-col gap-3">
            <Link to="/login" state={{ from: { pathname: '/portal/invite' } }} className={primaryButton}>Sign in</Link>
            <Link to="/signup" className="text-center text-sm">Create account</Link>
          </div>
        </>
      )}
    </main>
  )
}
