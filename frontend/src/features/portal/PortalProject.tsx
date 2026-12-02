import { useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { errorText } from '../crm/useCrm'
import { fieldClass, formatDate } from '../crm/crmFormat'
import { ACCEPTANCE_LABELS, SCOPE_STATUS_LABELS } from '../portalTeam/useClientWork'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { Progress } from './PortalClientPage'
import { PortalContracts } from './PortalContracts'
import { PortalInvoiceList } from './PortalInvoices'
import { useDecideRelease, useDecideScope, usePortalProject, type PortalProjectDetail } from './usePortal'

type Scope = PortalProjectDetail['scopeVersions'][number]
type ReleaseItem = PortalProjectDetail['releases'][number]

export function PortalProjectPage() {
  const { clientId = '', projectId = '' } = useParams()
  const project = usePortalProject(clientId, projectId)

  if (project.isPending) return <LoadingState label="Loading project" />
  if (!project.data) return <InlineAlert title="This project didn’t load" description="You may not have access to it any more." />
  const { scopeVersions, releases } = project.data
  const open = scopeVersions.find((v) => v.status === 'SENT')
  const pending = releases.filter((r) => r.status === 'PENDING')
  const decidedScopes = scopeVersions.filter((v) => v.decidedAt)
  const decidedReleases = releases.filter((r) => r.decidedAt)

  return (
    <section className="text-sm">
      <Link to={`/portal/clients/${clientId}`}>Back to projects</Link>
      <h1 className="mt-3 text-2xl font-semibold text-text-primary">{project.data.project.name}</h1>
      <Progress project={project.data.project} />
      {open && <ScopeDecision key={open.id} clientId={clientId} projectId={projectId} scope={open} />}
      {pending.length > 0 && (
        <section aria-label="Releases waiting for you" className="mt-8">
          <h2 className="text-lg font-semibold text-text-primary">Releases waiting for you</h2>
          {pending.map((r) => (
            <ReleaseDecision key={r.id} clientId={clientId} projectId={projectId} release={r} />
          ))}
        </section>
      )}
      <PortalContracts clientId={clientId} projectId={projectId} />
      <PortalInvoiceList clientId={clientId} projectId={projectId} />
      {(decidedScopes.length > 0 || decidedReleases.length > 0) && (
        <section aria-label="Past decisions" className="mt-8">
          <h2 className="text-lg font-semibold text-text-primary">Past decisions</h2>
          <ul className="mt-2 divide-y divide-border border-y border-border">
            {decidedScopes.map((v) => (
              <li key={v.id} className="py-2">
                Scope version {v.number}: {SCOPE_STATUS_LABELS[v.status]} by {v.decidedByName ?? 'a contact'} on{' '}
                {formatDate(v.decidedAt!)}
                {v.decisionComment && <span className="text-text-meta">, “{v.decisionComment}”</span>}
              </li>
            ))}
            {decidedReleases.map((r) => (
              <li key={r.id} className="py-2">
                Release {r.releaseName}: {ACCEPTANCE_LABELS[r.status]} by {r.decidedByName ?? 'a contact'} on{' '}
                {formatDate(r.decidedAt!)}
                {r.decisionComment && <span className="text-text-meta">, “{r.decisionComment}”</span>}
              </li>
            ))}
          </ul>
        </section>
      )}
    </section>
  )
}

function ScopeDecision({ clientId, projectId, scope }: { clientId: string; projectId: string; scope: Scope }) {
  const decide = useDecideScope(clientId, projectId)
  const [asking, setAsking] = useState(false)
  const [comment, setComment] = useState('')

  return (
    <section aria-label="Scope waiting for you" className="mt-8 rounded-lg border border-border bg-surface p-4">
      <h2 className="text-lg font-semibold text-text-primary">Scope waiting for you</h2>
      <p className="mt-1 text-xs text-text-meta">Version {scope.number}, sent {formatDate(scope.sentAt)}</p>
      <p className="mt-3 whitespace-pre-wrap">{scope.summary}</p>
      <ol className="mt-4 flex flex-col gap-3">
        {scope.stories.map((story) => (
          <li key={story.id} className="rounded border border-border p-3">
            <p className="font-medium text-text-primary">{story.title}</p>
            {story.asA && (
              <p className="mt-1">As {story.asA}, I want {story.iWant}, so that {story.soThat}.</p>
            )}
            {(story.acceptanceCriteria ?? []).length > 0 && (
              <ul className="mt-1 list-disc pl-5">
                {(story.acceptanceCriteria ?? []).map((c) => <li key={c}>{c}</li>)}
              </ul>
            )}
          </li>
        ))}
      </ol>
      {decide.error && <p role="alert" className="mt-3 text-error-text">{errorText(decide.error, 'Your decision wasn’t saved.')}</p>}
      {asking ? (
        <div className="mt-4 flex flex-col gap-2">
          <label className="flex flex-col gap-1">
            <span className="font-medium">What needs to change?</span>
            <textarea className={fieldClass} rows={3} maxLength={4000} value={comment} onChange={(e) => setComment(e.target.value)} />
          </label>
          <div className="flex gap-2">
            <button type="button" className={primaryButton} disabled={decide.isPending || !comment.trim()}
              onClick={() => decide.mutate({ versionId: scope.id, decision: 'REQUEST_CHANGES', number: scope.number, comment: comment.trim() })}>
              Send
            </button>
            <button type="button" className={quietButton} onClick={() => setAsking(false)}>Cancel</button>
          </div>
        </div>
      ) : (
        <div className="mt-4 flex gap-2">
          <button type="button" className={primaryButton} disabled={decide.isPending}
            onClick={() => decide.mutate({ versionId: scope.id, decision: 'APPROVE', number: scope.number })}>
            Approve scope
          </button>
          <button type="button" className={quietButton} onClick={() => setAsking(true)}>Ask for changes</button>
        </div>
      )}
    </section>
  )
}

function ReleaseDecision({ clientId, projectId, release }: { clientId: string; projectId: string; release: ReleaseItem }) {
  const decide = useDecideRelease(clientId, projectId)
  const [reporting, setReporting] = useState(false)
  const [comment, setComment] = useState('')

  return (
    <article className="mt-3 rounded-lg border border-border bg-surface p-4">
      <h3 className="font-semibold text-text-primary">{release.releaseName}</h3>
      <p className="text-xs text-text-meta">Signed off {formatDate(release.signedOffAt)}</p>
      {release.releaseNotes && <p className="mt-2 whitespace-pre-wrap">{release.releaseNotes}</p>}
      {decide.error && <p role="alert" className="mt-3 text-error-text">{errorText(decide.error, 'Your decision wasn’t saved.')}</p>}
      <div className="mt-3 flex gap-2">
        <button type="button" className={primaryButton} disabled={decide.isPending}
          onClick={() => decide.mutate({ acceptanceId: release.id, decision: 'ACCEPT' })}>
          Accept
        </button>
        {!reporting && (
          <button type="button" className={quietButton} onClick={() => setReporting(true)}>Report a problem</button>
        )}
      </div>
      {reporting && (
        <div className="mt-3 flex flex-col gap-2">
          <label className="flex flex-col gap-1">
            <span className="font-medium">Describe the problem</span>
            <textarea className={fieldClass} rows={3} maxLength={4000} value={comment} onChange={(e) => setComment(e.target.value)} />
          </label>
          <div className="flex gap-2">
            <button type="button" className={primaryButton} disabled={decide.isPending || !comment.trim()}
              onClick={() => decide.mutate({ acceptanceId: release.id, decision: 'REPORT_PROBLEM', comment: comment.trim() })}>
              Send
            </button>
            <button type="button" className={quietButton} onClick={() => setReporting(false)}>Cancel</button>
          </div>
        </div>
      )}
    </article>
  )
}
