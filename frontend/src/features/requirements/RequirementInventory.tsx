import { useState, type FormEvent } from 'react'
import { ApiError } from '../../api/client'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { ReusedNotice } from './ReusedNotice'
import { SourceRepairs } from './SourceRepairs'
import { primaryButton, quietButton } from './TestModeBanner'
import {
  useExtractRequirements,
  useInventory,
  useUpdateRequirement,
  type RequirementItem,
  type UnclaimedReason,
} from './useInventory'
import { isActiveRun, runErrorMessage } from './useRequirements'

const CATEGORIES: Record<RequirementItem['category'], string> = {
  FUNCTIONAL: 'Functional',
  NON_FUNCTIONAL: 'Non-functional',
  FRONTEND: 'Frontend',
  BACKEND: 'Backend',
  DATABASE: 'Database',
  AUTH: 'Authentication',
  API: 'API',
  INTEGRATION: 'Integration',
  MEDIA: 'Files and media',
  DEPLOYMENT: 'Deployment',
  TESTING: 'Testing',
  CONSTRAINT: 'Constraint',
}
const PRIORITIES: Record<RequirementItem['priority'], string> = {
  LOW: 'Low',
  MEDIUM: 'Medium',
  HIGH: 'High',
  URGENT: 'Urgent',
}
const STATUSES: Record<RequirementItem['status'], string> = {
  EXTRACTED: 'Extracted',
  NEEDS_CLARIFICATION: 'Needs clarification',
  DISMISSED: 'Dismissed',
}
const SOURCE_STATES: Record<NonNullable<RequirementItem['sourceState']>, string> = {
  VERIFIED: 'Source verified',
  NOT_IN_LATEST: 'Still in the document, not in the latest extraction',
  SOURCE_CHANGED: 'Source changed',
  REMOVED: 'Removed in the latest version',
  NEEDS_REVIEW: 'Source needs review',
  SUPERSEDED: 'Superseded',
  DISMISSED: '',
}
const REASONS: { reason: UnclaimedReason; label: string; note: string }[] = [
  { reason: 'TO_CHECK', label: 'To check', note: 'Anything here that must be built is missing above.' },
  { reason: 'SUMMARY', label: 'In a summary section', note: 'A timeline or list that may only repeat other lines.' },
  { reason: 'TABLE_HEADER', label: 'Table headings', note: 'Column names.' },
  { reason: 'NOTE', label: 'Notes', note: 'Who depends on whom.' },
]
const field = 'w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-text-primary'

function errorText(error: unknown, fallback: string) {
  return error instanceof ApiError ? error.message : fallback
}

function progress(step: string | null | undefined) {
  const part = /^PART_(\d+)_OF_(\d+)$/.exec(step ?? '')
  return part ? `Reading part ${part[1]} of ${part[2]}` : 'Reading the document'
}

export function RequirementInventory({
  orgId,
  documentId,
  canRun,
  canEdit,
}: {
  orgId: string
  documentId: string
  canRun: boolean
  canEdit: boolean
}) {
  const inventory = useInventory(orgId, documentId)
  const extract = useExtractRequirements(orgId, documentId)
  const update = useUpdateRequirement(orgId, documentId)
  const [openIds, setOpenIds] = useState<ReadonlySet<string>>(new Set())

  if (inventory.isPending) return <LoadingState label="Loading requirements" />
  if (!inventory.data?.items) {
    return (
      <InlineAlert title="Requirements didn’t load" description="Check your connection, then try again.">
        <button type="button" className={primaryButton} onClick={() => void inventory.refetch()}>
          Try again
        </button>
      </InlineAlert>
    )
  }

  const { items, unclaimed, checkedLines, lineCounts, coverage, repairs = [], latestRun } = inventory.data
  const running = extract.isPending || isActiveRun(latestRun)
  const reused = !running && Boolean(extract.data?.reused)
  const failed = !running && !reused && latestRun?.status === 'FAILED'
  const active = items.filter((item) => item.status !== 'DISMISSED')
  const unclear = active.filter((item) => item.status === 'NEEDS_CLARIFICATION').length
  const notFound = active.filter((item) => item.notFound).length
  const superseded = items.filter((item) => item.sourceState === 'SUPERSEDED').length
  const duplicates = repairs.filter((repair) => repair.kind === 'MARK_DUPLICATE').length
  const placeholders = repairs.filter((repair) => repair.kind === 'DISMISS_PLACEHOLDER').length
  const unverified = active.filter((item) => item.sourceState === 'NEEDS_REVIEW').length
  const noSource = active.filter((item) => item.lineRefs.length === 0).length
  const groups = REASONS.map((group) => ({
    ...group,
    lines: unclaimed.filter((line) => (line.reason ?? 'TO_CHECK') === group.reason),
  })).filter((group) => group.lines.length > 0)

  const allOpen = items.length > 0 && items.every((item) => openIds.has(item.id))

  function toggle(id: string) {
    setOpenIds((current) => {
      const next = new Set(current)
      if (!next.delete(id)) next.add(id)
      return next
    })
  }

  function setStatus(item: RequirementItem, status: 'EXTRACTED' | 'DISMISSED') {
    const { id, title, description, category, priority, version } = item
    update.mutate({ itemId: id, body: { title, description, category, priority, status, version } })
  }

  return (
    <section aria-labelledby="inventory-heading" className="mb-8">
      <div className="mb-2 flex min-h-9 flex-wrap items-center justify-between gap-3">
        <h3 id="inventory-heading" className="text-base font-semibold text-text-primary">
          Requirement inventory
        </h3>
        {canRun && (
          <button type="button" className={quietButton} disabled={running} onClick={() => extract.mutate(false)}>
            {items.length > 0 ? 'Extract again' : failed ? 'Try again' : 'Extract requirements'}
          </button>
        )}
      </div>
      <div aria-live="polite">
        {running && (
          <p role="status" className="text-sm text-info">
            {latestRun?.status === 'QUEUED' ? 'Waiting to start' : progress(latestRun?.currentStep)}
          </p>
        )}
        {failed && (
          <InlineAlert
            title="Extraction stopped"
            description={`${runErrorMessage(latestRun!.errorCode)} Parts already read are kept for the next try.`}
          />
        )}
        {reused && (
          <ReusedNotice
            message="Existing requirements reused. The document hasn’t changed."
            action="Re-extract from scratch"
            explanation="The AI reads the document again and uses tokens. Requirements keep their numbers, your edits stay, and any not found again are marked, not removed."
            canRun={canRun}
            onConfirm={() => extract.mutate(true)}
          />
        )}
        {extract.error && (
          <p role="alert" className="mt-2 text-sm text-error-text">
            {errorText(extract.error, 'The extraction didn’t start. Check your connection, then try again.')}
          </p>
        )}
        {update.error && (
          <p role="alert" className="mt-2 text-sm text-error-text">
            {errorText(update.error, 'The change wasn’t saved. Check your connection, then try again.')}
          </p>
        )}
      </div>
      {inventory.data.documentChanged && !running && (
        <p role="status" className="mb-2 text-sm text-info">
          Document changed. Extract again to update this list.
        </p>
      )}
      {items.length === 0 ? (
        !running && (
          <p className="max-w-prose text-sm leading-6">
            Extract requirements to list everything the document asks for, each traced to its lines.
          </p>
        )
      ) : (
        <>
          <div className="mb-3 space-y-1 text-sm text-text-meta">
            <p>
              {active.length} requirements · {unclear} need clarification · {unclaimed.length} of {checkedLines} lines
              to check not claimed
            </p>
            {coverage && coverage.statements > 0 && (
              <p>
                Verified source coverage: {coverage.verified} of {coverage.statements} statements (
                {Math.floor((100 * coverage.verified) / coverage.statements)}%) · {coverage.toValidate} to validate ·{' '}
                {superseded} superseded
              </p>
            )}
            <p>
              {active.length - duplicates - placeholders} unique · {duplicates} possible duplicates · {placeholders}{' '}
              placeholders · {unverified} sources not verified · {noSource} without a source
            </p>
            {lineCounts?.everyLine && (
              <p>
                All {lineCounts.total} lines: {lineCounts.inRequirements} in requirements · {lineCounts.headings}{' '}
                headings · {lineCounts.leadIns} list introductions · {lineCounts.dividers} dividers ·{' '}
                {lineCounts.toReview} to review
              </p>
            )}
            {lineCounts && !lineCounts.everyLine && (
              <p className="text-info">
                This list was made before every line was counted. Extract again to account for all of them.
              </p>
            )}
            {unclaimed.length > 0 && (
              <p className="text-info">
                Not complete: {unclaimed.length} {unclaimed.length === 1 ? 'line still needs' : 'lines still need'} review.
              </p>
            )}
            {notFound > 0 && (
              <p className="text-info">
                {notFound} requirements were not found in the latest extraction. They are kept until you dismiss them.
              </p>
            )}
          </div>
          {repairs.length > 0 && (
            <SourceRepairs
              orgId={orgId}
              documentId={documentId}
              repairs={repairs}
              canEdit={canEdit}
              busy={running}
            />
          )}
          <div className="mb-2 flex justify-end">
            <button
              type="button"
              className={quietButton}
              onClick={() => setOpenIds(new Set(allOpen ? [] : items.map((item) => item.id)))}
            >
              {allOpen ? 'Collapse all' : 'Expand all'}
            </button>
          </div>
          <div className="overflow-x-auto rounded-lg border border-border bg-surface">
            <table className="w-full text-left text-sm">
              <thead className="border-b border-border text-xs text-text-meta">
                <tr>
                  <th scope="col" className="px-3 py-2 font-medium">ID</th>
                  <th scope="col" className="px-3 py-2 font-medium">Requirement</th>
                  <th scope="col" className="hidden px-3 py-2 font-medium md:table-cell">Category</th>
                  <th scope="col" className="hidden px-3 py-2 font-medium lg:table-cell">Source section</th>
                  <th scope="col" className="hidden px-3 py-2 font-medium sm:table-cell">Priority</th>
                  <th scope="col" className="px-3 py-2 font-medium">Status</th>
                </tr>
              </thead>
              <tbody>
                {items.map((item) => (
                  <tr key={item.id} className="border-b border-hairline align-top last:border-b-0">
                    <td className="px-3 py-2.5 font-mono text-xs whitespace-nowrap text-text-meta">{item.code}</td>
                    <td className="max-w-md px-3 py-2.5 break-words">
                      <button
                        type="button"
                        aria-expanded={openIds.has(item.id)}
                        className="text-left font-medium text-text-primary hover:underline"
                        onClick={() => toggle(item.id)}
                      >
                        {item.title}
                      </button>
                      {openIds.has(item.id) && (
                        <Details item={item} canEdit={canEdit} orgId={orgId} documentId={documentId} />
                      )}
                    </td>
                    <td className="hidden px-3 py-2.5 md:table-cell">{CATEGORIES[item.category]}</td>
                    <td className="hidden px-3 py-2.5 text-text-meta lg:table-cell">{item.section || '—'}</td>
                    <td className="hidden px-3 py-2.5 sm:table-cell">{PRIORITIES[item.priority]}</td>
                    <td className="px-3 py-2.5">
                      <span className="block">{STATUSES[item.status]}</span>
                      <span className="block text-xs text-text-meta">
                        {item.edited ? 'Edited by a person' : item.sourceText ? 'From document' : 'AI suggestion'}
                      </span>
                      {item.sourceState && item.sourceState !== 'DISMISSED' && (
                        <span className={`block text-xs ${item.sourceState === 'VERIFIED' ? 'text-text-meta' : 'text-info'}`}>
                          {SOURCE_STATES[item.sourceState]}
                          {item.sourceState === 'SUPERSEDED' && ` by ${item.supersededBy?.join(', ')}`}
                        </span>
                      )}
                      {canEdit && (
                        <button
                          type="button"
                          className="text-xs text-info hover:underline disabled:opacity-50"
                          disabled={update.isPending || running}
                          aria-label={`${item.status === 'DISMISSED' ? 'Restore' : 'Dismiss'} ${item.code}`}
                          onClick={() => setStatus(item, item.status === 'DISMISSED' ? 'EXTRACTED' : 'DISMISSED')}
                        >
                          {item.status === 'DISMISSED' ? 'Restore' : 'Dismiss'}
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {unclaimed.length > 0 && (
            <details className="mt-3 rounded-lg border border-border bg-surface px-4 py-3">
              <summary className="cursor-pointer text-sm font-medium text-text-primary">
                Lines to review ({unclaimed.length})
              </summary>
              {groups.map((group) => (
                <div key={group.reason} className="mt-3">
                  <h4 className="text-sm font-medium text-text-primary">
                    {group.label} ({group.lines.length})
                  </h4>
                  <p className="text-xs text-text-meta">{group.note}</p>
                  <ul className="mt-1 space-y-1 text-sm break-words">
                    {group.lines.map((line) => (
                      <li key={line.number}>
                        {line.text}
                        {line.section && <span className="text-text-meta"> ({line.section})</span>}
                      </li>
                    ))}
                  </ul>
                </div>
              ))}
            </details>
          )}
        </>
      )}
    </section>
  )
}

function Details({
  item,
  canEdit,
  orgId,
  documentId,
}: {
  item: RequirementItem
  canEdit: boolean
  orgId: string
  documentId: string
}) {
  const update = useUpdateRequirement(orgId, documentId)
  const [editing, setEditing] = useState(false)

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    update.mutate(
      {
        itemId: item.id,
        body: {
          title: String(form.get('title')),
          description: String(form.get('description')),
          category: form.get('category') as RequirementItem['category'],
          priority: form.get('priority') as RequirementItem['priority'],
          status: 'EXTRACTED',
          version: item.version,
        },
      },
      { onSuccess: () => setEditing(false) },
    )
  }

  if (editing) {
    return (
      <form className="mt-2 space-y-2" onSubmit={save}>
        <input name="title" aria-label="Title" required maxLength={200} defaultValue={item.title} className={field} />
        <textarea
          name="description"
          aria-label="Description"
          required
          maxLength={2000}
          rows={4}
          defaultValue={item.description}
          className={field}
        />
        <select name="category" aria-label="Category" defaultValue={item.category} className={field}>
          {Object.entries(CATEGORIES).map(([value, label]) => (
            <option key={value} value={value}>{label}</option>
          ))}
        </select>
        <select name="priority" aria-label="Priority" defaultValue={item.priority} className={field}>
          {Object.entries(PRIORITIES).map(([value, label]) => (
            <option key={value} value={value}>{label}</option>
          ))}
        </select>
        {update.error && (
          <p role="alert" className="text-sm text-error-text">
            {errorText(update.error, 'The change wasn’t saved.')}
          </p>
        )}
        <div className="flex gap-2">
          <button type="submit" className={primaryButton} disabled={update.isPending}>Save</button>
          <button type="button" className={quietButton} onClick={() => setEditing(false)}>Cancel</button>
        </div>
      </form>
    )
  }
  return (
    <div className="mt-2 space-y-2 font-normal">
      <p className="leading-6">{item.description}</p>
      <p className="text-xs text-text-meta">Module: {item.module}</p>
      {item.question && <p className="text-sm text-info">{item.question}</p>}
      {item.sourceText ? (
        <blockquote className="border-l-2 border-border pl-3 text-xs whitespace-pre-wrap text-text-meta">
          {item.sourceText}
        </blockquote>
      ) : (
        <p className="text-xs text-error-text">No source line in the document.</p>
      )}
      {item.history && item.history.length > 0 && (
        <div className="text-xs text-text-meta">
          <p>Earlier wording</p>
          <ul className="mt-1 space-y-1">
            {item.history.map((entry) => (
              <li key={entry.at}>
                {String(entry.before.title)}: {String(entry.before.description)}
              </li>
            ))}
          </ul>
        </div>
      )}
      {canEdit && item.status !== 'DISMISSED' && (
        <button type="button" className={quietButton} onClick={() => setEditing(true)}>Edit</button>
      )}
    </div>
  )
}
