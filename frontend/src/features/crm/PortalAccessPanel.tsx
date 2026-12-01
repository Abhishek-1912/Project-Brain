import { useState } from 'react'
import { Dialog } from '../../components/Dialog'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { fieldClass, formatDate } from './crmFormat'
import {
  errorText,
  portalInviteLink,
  useCancelInvite,
  useInviteContact,
  usePortalAccess,
  useRevokePortalAccess,
  type Contact,
} from './useCrm'

const STATE_LABELS = { NONE: 'No access', INVITED: 'Invited', ACTIVE: 'Has access' } as const

/** Each contact's portal state with Invite, Cancel invite and Remove access. The link is shown once. */
export function PortalAccessPanel({ orgId, clientId, contacts }: { orgId: string; clientId: string; contacts: Contact[] }) {
  const access = usePortalAccess(orgId, clientId)
  const invite = useInviteContact(orgId)
  const cancel = useCancelInvite(orgId)
  const revoke = useRevokePortalAccess(orgId)
  const [link, setLink] = useState<string | null>(null)
  const emails = new Map(contacts.map((c) => [c.id, c.email]))
  const failure = invite.error ?? cancel.error ?? revoke.error

  return (
    <section aria-label="Portal access" className="mt-6">
      <h3 className="mb-1 font-semibold text-text-primary">Portal access</h3>
      <p className="mb-2 text-sm text-text-meta">
        A contact with access signs in with their email and sees only this client’s projects.
      </p>
      {(access.data ?? []).length === 0 ? (
        <p className="text-sm text-text-meta">Add a contact to invite them.</p>
      ) : (
        <ul className="divide-y divide-border border-y border-border">
          {(access.data ?? []).map((row) => (
            <li key={row.contactId} className="flex flex-wrap items-center justify-between gap-3 py-2 text-sm">
              <span>
                {row.name}
                <span className="ml-2 text-text-meta">
                  {STATE_LABELS[row.state]}
                  {row.state === 'INVITED' && row.expiresAt && `, until ${formatDate(row.expiresAt)}`}
                </span>
              </span>
              <span className="flex gap-2">
                {row.state !== 'ACTIVE' && (
                  <button type="button" className={quietButton} disabled={!emails.get(row.contactId) || invite.isPending}
                    title={emails.get(row.contactId) ? undefined : 'Add an email address to invite this contact.'}
                    onClick={() => invite.mutate(row.contactId, { onSuccess: (created) => setLink(portalInviteLink(created.token)) })}>
                    {row.state === 'INVITED' ? `New link for ${row.name}` : `Invite ${row.name}`}
                  </button>
                )}
                {row.state === 'INVITED' && row.inviteId && (
                  <button type="button" className={quietButton} onClick={() => cancel.mutate(row.inviteId!)}>
                    Cancel invite
                  </button>
                )}
                {row.state === 'ACTIVE' && (
                  <button type="button" className={quietButton} onClick={() => revoke.mutate(row.contactId)}>
                    Remove access
                  </button>
                )}
              </span>
            </li>
          ))}
        </ul>
      )}
      {failure && <p role="alert" className="mt-2 text-sm text-error-text">{errorText(failure, 'That didn’t work. Try again.')}</p>}
      {link && (
        <Dialog title="Portal invite link" onClose={() => setLink(null)}>
          <p className="mt-3 text-sm leading-6">
            Send this link to the contact yourself. It works once, for 7 days, and only when they sign in with the
            invited email. You won’t see it again.
          </p>
          <input readOnly className={`${fieldClass} mt-3 font-mono text-xs`} value={link} aria-label="Invite link"
            onFocus={(e) => e.target.select()} />
          <div className="mt-4 flex justify-end">
            <button type="button" className={primaryButton} onClick={() => setLink(null)}>Done</button>
          </div>
        </Dialog>
      )}
    </section>
  )
}
