import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { ApiError } from '../../api/client'
import { Dialog } from '../../components/Dialog'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { ReleaseClientCard } from '../portalTeam/ReleaseClientCard'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useProject } from '../projects/useProjects'
import { downloadReleaseNotes } from './releaseFile'
import { SEVERITY_LABELS } from './useDefects'
import { useAvailableItems, useRelease, useReleaseActions, type Release, type ReleaseItem } from './useReleases'

const primaryButton =
  'rounded-md bg-primary px-3 py-2 text-sm font-medium text-on-primary hover:bg-primary-hover disabled:opacity-60'
const quietButton =
  'rounded-md border border-border px-3 py-2 text-sm text-text-secondary hover:text-text-primary disabled:opacity-60'
const dangerButton =
  'rounded-md px-2 py-2 text-sm text-error-text hover:bg-error-tint disabled:opacity-60'
const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })

function messageOf(caught: unknown) {
  return caught instanceof ApiError && caught.problem.detail
    ? caught.problem.detail
    : 'That didn’t finish. Check your connection and try again.'
}

function itemKind(item: ReleaseItem) {
  return item.type === 'DEFECT' && item.severity ? `Defect, ${SEVERITY_LABELS[item.severity]}` : 'Task'
}

type Actions = ReturnType<typeof useReleaseActions>

function SignOffDialog({
  release,
  actions,
  onClose,
}: {
  release: Release
  actions: Actions
  onClose(): void
}) {
  const [error, setError] = useState<string | null>(null)
  const [openDefects, setOpenDefects] = useState<string | null>(null)

  async function signOff(confirmOpenDefects: boolean) {
    setError(null)
    try {
      await actions.signOff.mutateAsync({ confirmOpenDefects, version: release.version })
      onClose()
    } catch (caught) {
      const code = caught instanceof ApiError ? (caught.problem as { code?: string }).code : undefined
      if (code === 'OPEN_DEFECTS') setOpenDefects(messageOf(caught))
      else setError(messageOf(caught))
    }
  }

  return (
    <Dialog title={`Sign off ${release.name}?`} onClose={onClose}>
      <p className="mt-2 text-sm leading-6">
        Signing off locks this release. It can’t be changed afterwards, and its tasks can’t be reopened.
      </p>
      {openDefects && (
        <p className="mt-3 rounded-md bg-warning-tint p-3 text-sm text-text-primary">{openDefects}</p>
      )}
      {error && <p role="alert" className="mt-3 text-sm text-error-text">{error}</p>}
      <div className="mt-5 flex justify-end gap-3">
        <button type="button" className={quietButton} onClick={onClose}>Cancel</button>
        <button type="button" className={primaryButton} disabled={actions.signOff.isPending}
          onClick={() => void signOff(Boolean(openDefects))}>
          {openDefects ? 'Sign off anyway' : 'Sign off release'}
        </button>
      </div>
    </Dialog>
  )
}

export function ReleaseDetail() {
  const { org } = useCurrentOrg()
  const { projectId = '', releaseId = '' } = useParams()
  const release = useRelease(org.id, releaseId)
  const back = `/orgs/${org.id}/projects/${projectId}/releases`

  if (release.isPending) return <LoadingState label="Loading release" />
  if (!release.data) {
    return (
      <InlineAlert title="Release didn’t load" description="It may not exist in this project.">
        <Link to={back}>Back to releases</Link>
      </InlineAlert>
    )
  }
  return <ReleaseView key={release.data.id} release={release.data} back={back} />
}

function ReleaseView({ release, back }: { release: Release; back: string }) {
  const { org, can } = useCurrentOrg()
  const navigate = useNavigate()
  const project = useProject(org.id, release.projectId)
  const actions = useReleaseActions(org.id, release.id)
  const signed = release.status === 'SIGNED_OFF'
  const editable = !signed && can('MANAGE_PROJECTS') && project.data?.status === 'ACTIVE'
  const available = useAvailableItems(org.id, release.projectId, editable)
  // null means unchanged, so a save or a reload shows the stored value again.
  const [typed, setTyped] = useState<string | null>(null)
  const [picked, setPicked] = useState<Set<string> | null>(null)
  const [replacing, setReplacing] = useState<'draft' | 'improve' | null>(null)
  const [signing, setSigning] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const stored = release.notes ?? ''
  const notes = typed ?? stored
  const notesChanged = notes !== stored
  const current = new Set(release.items.map((item) => item.id))
  const selected = picked ?? current
  const choices = [
    ...release.items,
    ...(available.data ?? []).filter((item) => !current.has(item.id)),
  ]
  const itemsChanged = selected.size !== current.size || [...selected].some((id) => !current.has(id))
  const rewriting = actions.draftNotes.isPending || actions.improveNotes.isPending

  async function attempt(work: () => Promise<unknown>) {
    setError(null)
    try {
      await work()
    } catch (caught) {
      setError(messageOf(caught))
    }
  }

  const rewrite = (kind: 'draft' | 'improve') =>
    attempt(async () => {
      setTyped(
        kind === 'draft'
          ? await actions.draftNotes.mutateAsync()
          : await actions.improveNotes.mutateAsync(notes),
      )
    })

  // Asks first, so typed notes are never replaced by surprise and no AI call is wasted.
  const askToRewrite = (kind: 'draft' | 'improve') => {
    if (notes.trim()) setReplacing(kind)
    else void rewrite(kind)
  }

  function toggle(id: string) {
    const next = new Set(selected)
    if (next.has(id)) next.delete(id)
    else next.add(id)
    setPicked(next)
  }

  return (
    <section className="text-sm">
      <Link to={back}>Back to releases</Link>
      <div className="mt-3 flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-semibold break-words text-text-primary">{release.name}</h2>
        <span className="rounded bg-primary-dim px-2 py-0.5 text-xs text-text-primary">
          {signed ? 'Signed off' : 'Draft'}
        </span>
      </div>
      {signed && release.signedOffAt && (
        <p className="mt-1 text-text-meta">Locked on {dateFormat.format(new Date(release.signedOffAt))}.</p>
      )}
      {signed && (release.gitTag || release.githubError) && (
        <div className="mt-3 flex flex-wrap items-center gap-3">
          {release.gitTag && <span>Git tag <span className="font-mono">{release.gitTag}</span></span>}
          {release.githubReleaseUrl && (
            <a href={release.githubReleaseUrl} target="_blank" rel="noreferrer" className="underline">
              GitHub release
            </a>
          )}
          {release.githubError && <span className="text-warning">{release.githubError}</span>}
          {release.githubError && can('SIGN_OFF_RELEASES') && (
            <button type="button" className={quietButton} disabled={actions.retry.isPending}
              onClick={() => void attempt(() => actions.retry.mutateAsync())}>
              Retry GitHub
            </button>
          )}
        </div>
      )}
      {error && <p role="alert" className="mt-3 rounded-md bg-error-tint p-3 text-error-text">{error}</p>}

      <h3 className="mt-6 text-base font-semibold text-text-primary">Items</h3>
      {editable ? (
        <>
          {choices.length === 0 && <p className="mt-2 text-text-meta">No Done tasks are waiting for a release.</p>}
          <ul className="mt-2 flex flex-col gap-1">
            {choices.map((item) => (
              <li key={item.id}>
                <label className="flex items-baseline gap-2">
                  <input type="checkbox" checked={selected.has(item.id)} onChange={() => toggle(item.id)} />
                  <span className="break-words text-text-primary">{item.title}</span>
                  <span className="text-xs text-text-meta">{itemKind(item)}</span>
                </label>
              </li>
            ))}
          </ul>
          <button type="button" className={`${quietButton} mt-3`}
            disabled={!itemsChanged || actions.saveItems.isPending}
            onClick={() =>
              void attempt(async () => {
                await actions.saveItems.mutateAsync({
                  taskIds: choices.filter((item) => selected.has(item.id)).map((item) => item.id),
                  version: release.version,
                })
                setPicked(null)
              })
            }>
            Save items
          </button>
        </>
      ) : (
        <ul className="mt-2 flex flex-col gap-1">
          {release.items.map((item) => (
            <li key={item.id}>
              <span className="break-words text-text-primary">{item.title}</span>{' '}
              <span className="text-xs text-text-meta">{itemKind(item)}</span>
            </li>
          ))}
        </ul>
      )}

      <h3 className="mt-6 text-base font-semibold text-text-primary">Notes</h3>
      {editable ? (
        <>
          <textarea
            aria-label="Release notes"
            className="mt-2 min-h-64 w-full resize-y rounded-md border border-border bg-surface-low px-3 py-2 font-mono text-sm text-text-primary"
            maxLength={50000}
            value={notes}
            onChange={(event) => setTyped(event.target.value)}
          />
          <div className="mt-2 flex flex-wrap gap-2">
            <button type="button" className={quietButton} disabled={rewriting} onClick={() => askToRewrite('draft')}>
              Draft notes
            </button>
            <button type="button" className={quietButton} disabled={rewriting || !notes.trim()}
              onClick={() => askToRewrite('improve')}>
              Improve with AI
            </button>
            <button type="button" className={primaryButton}
              disabled={!notesChanged || rewriting || actions.saveNotes.isPending}
              onClick={() =>
                void attempt(async () => {
                  await actions.saveNotes.mutateAsync({ notes: notes || null, version: release.version })
                  setTyped(null)
                })
              }>
              Save notes
            </button>
          </div>
          {rewriting && <p className="mt-2 text-text-meta">Writing the notes…</p>}
        </>
      ) : (
        <p className="mt-2 break-words whitespace-pre-wrap">{stored || 'No notes.'}</p>
      )}

      <div className="mt-6 flex flex-wrap items-center gap-3 border-t border-border pt-4">
        <button type="button" className={quietButton} onClick={() => downloadReleaseNotes(release.name, release.notes)}>
          Download as Markdown
        </button>
        {editable && can('SIGN_OFF_RELEASES') && (
          <button type="button" className={primaryButton} disabled={notesChanged || itemsChanged}
            onClick={() => setSigning(true)}>
            Sign off
          </button>
        )}
        {editable && (
          <button type="button" className={dangerButton} onClick={() => setDeleting(true)}>Delete draft</button>
        )}
        {editable && (notesChanged || itemsChanged) && (
          <p className="text-text-meta">Save your changes before signing off.</p>
        )}
      </div>

      {replacing && (
        <Dialog title="Replace the notes?" onClose={() => setReplacing(null)}>
          <p className="mt-2 text-sm leading-6">The text in the editor will be replaced. Nothing is saved yet.</p>
          <div className="mt-5 flex justify-end gap-3">
            <button type="button" className={quietButton} onClick={() => setReplacing(null)}>Keep my notes</button>
            <button type="button" className={primaryButton}
              onClick={() => {
                const kind = replacing
                setReplacing(null)
                void rewrite(kind)
              }}>
              Replace notes
            </button>
          </div>
        </Dialog>
      )}
      {signing && <SignOffDialog release={release} actions={actions} onClose={() => setSigning(false)} />}
      {deleting && (
        <Dialog title={`Delete ${release.name}?`} onClose={() => setDeleting(false)}>
          <p className="mt-2 text-sm leading-6">The draft and its notes are removed. The tasks stay.</p>
          <div className="mt-5 flex justify-end gap-3">
            <button type="button" className={quietButton} onClick={() => setDeleting(false)}>Keep draft</button>
            <button type="button" className={dangerButton} disabled={actions.remove.isPending}
              onClick={() => {
                setDeleting(false)
                void attempt(async () => {
                  await actions.remove.mutateAsync()
                  navigate(back)
                })
              }}>
              Delete release
            </button>
          </div>
        </Dialog>
      )}
      <ReleaseClientCard release={release} />
    </section>
  )
}
