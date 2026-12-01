import type { Release } from '../quality/useReleases'
import { errorText } from '../crm/useCrm'
import { formatDate } from '../crm/crmFormat'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton } from '../requirements/TestModeBanner'
import { ACCEPTANCE_LABELS, useProjectClient, useReleaseAcceptance, useSendRelease } from './useClientWork'

/** On a release: whether the client accepted it, and Send to client for the Owner once it is signed off. */
export function ReleaseClientCard({ release }: { release: Release }) {
  const { org, can } = useCurrentOrg()
  const acceptance = useReleaseAcceptance(org.id, release.id)
  const client = useProjectClient(org.id, release.projectId)
  const send = useSendRelease(org.id, release.id)
  const canSend = can('SIGN_OFF_RELEASES') && release.status === 'SIGNED_OFF' && Boolean(client.data)

  return (
    <section aria-label="Client acceptance" className="mt-6 rounded-lg border border-border bg-surface p-4 text-sm">
      <h3 className="font-semibold text-text-primary">Client acceptance</h3>
      {acceptance.data ? (
        <div className="mt-1">
          <p>
            {ACCEPTANCE_LABELS[acceptance.data.status]}
            {acceptance.data.decidedAt &&
              ` by ${acceptance.data.decidedByName ?? 'a contact'} on ${formatDate(acceptance.data.decidedAt)}`}
          </p>
          {acceptance.data.decisionComment && <p className="mt-1">“{acceptance.data.decisionComment}”</p>}
        </div>
      ) : (
        <p className="mt-1 text-text-meta">
          {client.data
            ? release.status === 'SIGNED_OFF'
              ? `Not sent to ${client.data.name} yet.`
              : 'Sign off the release before sending it to the client.'
            : 'This project has no client.'}
        </p>
      )}
      {!acceptance.data && !acceptance.isPending && canSend && (
        <button type="button" className={`${primaryButton} mt-3`} disabled={send.isPending} onClick={() => send.mutate()}>
          Send to client
        </button>
      )}
      {send.error && <p role="alert" className="mt-2 text-error-text">{errorText(send.error, 'It wasn’t sent.')}</p>}
    </section>
  )
}
