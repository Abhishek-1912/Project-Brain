import { useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { errorText } from '../crm/useCrm'
import { fieldClass, formatDate, labelClass } from '../crm/crmFormat'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { ContractList } from './ContractList'
import {
  SCOPE_STATUS_LABELS,
  useProjectClient,
  useScopeStories,
  useScopeVersions,
  useSendScope,
  useWithdrawScope,
  type ScopeVersion,
} from './useClientWork'

/** The project's Client tab: who the client is, and the scope versions sent to them. */
export function ProjectClientPage() {
  const { org, can } = useCurrentOrg()
  const { projectId = '' } = useParams()
  const client = useProjectClient(org.id, projectId)
  const scopes = useScopeVersions(org.id, projectId)
  const withdraw = useWithdrawScope(org.id, projectId)
  const [composing, setComposing] = useState(false)
  const back = `/orgs/${org.id}/projects/${projectId}`

  if (client.isPending || scopes.isPending) return <LoadingState label="Loading client work" />
  if (client.isError || !scopes.data) {
    return <InlineAlert title="Client work didn’t load" description="Check your connection, then try again." />
  }
  const versions = scopes.data.versions
  const agreed = versions.find((v) => v.status === 'APPROVED')?.id

  return (
    <section className="text-sm">
      <Link to={back}>Back to project</Link>
      <h2 className="mt-3 text-lg font-semibold text-text-primary">Client</h2>
      {!client.data ? (
        <p className="mt-2 text-text-meta">Not linked to a client. Owners and Admins link projects from the CRM.</p>
      ) : (
        <>
          <p className="mt-1">{client.data.name}</p>
          <div className="mt-5 mb-2 flex flex-wrap items-center justify-between gap-3">
            <h3 className="font-semibold text-text-primary">Scope versions</h3>
            {!composing && (
              <button type="button" className={primaryButton} onClick={() => setComposing(true)}>
                New scope version
              </button>
            )}
          </div>
          {composing && (
            <ScopeVersionForm orgId={org.id} projectId={projectId} portalAccess={scopes.data.hasPortalAccess}
              onDone={() => setComposing(false)} />
          )}
          {versions.length === 0 ? (
            <p className="text-text-meta">No scope sent yet.</p>
          ) : (
            <ul aria-label="Scope versions" className="divide-y divide-border border-y border-border">
              {versions.map((v) => (
                <ScopeVersionRow key={v.id} version={v} agreed={v.id === agreed}
                  onWithdraw={() => withdraw.mutate(v.id)} />
              ))}
            </ul>
          )}
          {withdraw.error && <p role="alert" className="mt-2 text-error-text">{errorText(withdraw.error, 'It wasn’t withdrawn.')}</p>}
          {can('MANAGE_COMMERCIAL') && <ContractList orgId={org.id} projectId={projectId} scopes={versions} />}
        </>
      )}
    </section>
  )
}

function ScopeVersionRow({ version, agreed, onWithdraw }: { version: ScopeVersion; agreed: boolean; onWithdraw(): void }) {
  return (
    <li className="py-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="font-medium text-text-primary">
          Version {version.number}
          <span className="ml-2 font-normal text-text-meta">{SCOPE_STATUS_LABELS[version.status]}</span>
          {agreed && <span className="ml-2 rounded bg-success-tint px-1.5 py-0.5 text-xs text-success">Agreed scope</span>}
        </span>
        {version.status === 'SENT' && (
          <button type="button" className={quietButton} onClick={onWithdraw}>Withdraw</button>
        )}
      </div>
      <p className="mt-1 whitespace-pre-wrap">{version.summary}</p>
      <p className="mt-1 text-xs text-text-meta">
        {version.stories.length} {version.stories.length === 1 ? 'story' : 'stories'}, sent {formatDate(version.sentAt)}
        {version.decidedAt && `, decided by ${version.decidedByName ?? 'a contact'} on ${formatDate(version.decidedAt)}`}
      </p>
      {version.decisionComment && <p className="mt-1 rounded bg-surface px-2 py-1">“{version.decisionComment}”</p>}
    </li>
  )
}

function ScopeVersionForm({ orgId, projectId, portalAccess, onDone }: {
  orgId: string
  projectId: string
  portalAccess: boolean
  onDone(): void
}) {
  const stories = useScopeStories(orgId, projectId)
  const send = useSendScope(orgId, projectId)
  const [summary, setSummary] = useState('')
  const [unticked, setUnticked] = useState<Set<string>>(new Set())
  const chosen = (stories.data ?? []).filter((s) => !unticked.has(s.id)).map((s) => s.id)

  function toggle(id: string) {
    setUnticked((current) => {
      const next = new Set(current)
      if (next.has(id)) next.delete(id)
      else next.add(id)
      return next
    })
  }

  function submit(event: FormEvent) {
    event.preventDefault()
    send.mutate({ summary: summary.trim(), storyIds: chosen }, { onSuccess: onDone })
  }

  return (
    <form className="mb-4 rounded-lg border border-border bg-surface p-4" onSubmit={submit}>
      {!portalAccess && (
        <p role="status" className="mb-3 text-text-meta">
          Nobody at the client can see it yet. Invite a contact from the client’s CRM page.
        </p>
      )}
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Summary</span>
        <textarea className={fieldClass} rows={3} maxLength={10000} value={summary} onChange={(e) => setSummary(e.target.value)} />
      </label>
      <fieldset className="mt-3">
        <legend className={labelClass}>Approved stories</legend>
        {stories.isPending ? (
          <p className="text-text-meta">Loading stories</p>
        ) : (stories.data ?? []).length === 0 ? (
          <p className="text-text-meta">This project has no approved stories yet.</p>
        ) : (
          (stories.data ?? []).map((s) => (
            <label key={s.id} className="mt-1 flex items-center gap-2">
              <input type="checkbox" checked={!unticked.has(s.id)} onChange={() => toggle(s.id)} />
              {s.title}
            </label>
          ))
        )}
      </fieldset>
      <p className="mt-3 text-xs text-text-meta">The client sees a frozen copy. Later story changes need a new version.</p>
      {send.error && <p role="alert" className="mt-2 text-error-text">{errorText(send.error, 'The scope wasn’t sent.')}</p>}
      <div className="mt-3 flex gap-2">
        <button type="submit" className={primaryButton} disabled={send.isPending || !summary.trim() || chosen.length === 0}>
          Send to client
        </button>
        <button type="button" className={quietButton} onClick={onDone}>Cancel</button>
      </div>
    </form>
  )
}
