import { useId, useState } from 'react'
import { Link } from 'react-router-dom'
import { ApiError } from '../../api/client'
import { isActive, useTaskRuns } from '../agentRuns/useAgentRuns'
import { usePullRequest } from '../delivery/useDelivery'
import { useCurrentOrg } from '../organizations/useOrganizations'
import type { Task } from '../tasks/useTasks'
import { useProjectTeam, type ProjectTeam } from '../team/useProjectTeam'
import {
  QUEUE_LOOKUP_SIZE,
  reviewReason,
  useMyReviews,
  useReviewAction,
  useTaskReviews,
  type ReviewAction,
  type ReviewQueueItem,
  type TaskReview,
} from './useReviews'

const primaryButton =
  'rounded-md bg-primary px-3 py-2 text-sm font-medium text-on-primary hover:bg-primary-hover disabled:opacity-60'
const quietButton =
  'rounded-md border border-border px-3 py-2 text-sm text-text-secondary hover:text-text-primary disabled:opacity-60'
const rejectButton =
  'rounded-md border border-error px-3 py-2 text-sm text-error-text hover:bg-error-tint disabled:opacity-60'

const ACTION_VERBS: Record<TaskReview['action'], string> = {
  SUBMITTED: 'submitted',
  APPROVED: 'approved',
  REJECTED: 'rejected',
  WITHDRAWN: 'withdrew',
  REOPENED: 'reopened',
  STALE: 'approved earlier, but new commits arrived after',
  TESTING_PASSED: 'passed testing',
  TESTING_FAILED: 'failed testing',
}

const timeFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })

function hasEligibleApprover(team: ProjectTeam, jobRoleId: string, submitterId?: string) {
  const eligible = (userId: string) => userId !== submitterId
  const holders = team.members.filter(
    (member) => member.role !== 'VIEWER' && member.jobRoleIds.includes(jobRoleId) && eligible(member.userId),
  )
  return (
    holders.length > 0 ||
    team.members.some((member) => member.role === 'OWNER' && eligible(member.userId))
  )
}

interface TaskReviewSectionProps {
  orgId: string
  task: Task
  knownQueueItem?: ReviewQueueItem
  dirty?: boolean
  readOnly?: boolean
  onTaskChanged?(task: Task): void
  onReload?(): Promise<void>
}

export function TaskReviewSection({
  orgId,
  task,
  knownQueueItem,
  dirty = false,
  readOnly = false,
  onTaskChanged,
  onReload,
}: TaskReviewSectionProps) {
  const { org } = useCurrentOrg()
  const commentId = useId()
  const history = useTaskReviews(orgId, task.id)
  const inReview = task.status === 'IN_REVIEW'
  const queue = useMyReviews(orgId, 0, QUEUE_LOOKUP_SIZE, !readOnly && inReview)
  const reviewAction = useReviewAction(orgId, task.projectId)
  const [comment, setComment] = useState('')
  const [commentError, setCommentError] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [stale, setStale] = useState(false)
  const [warning, setWarning] = useState<string | null>(null)
  const pullRequest = usePullRequest(orgId, task.id, false)
  const listed = queue.data?.items.find((item) => item.task.id === task.id)
  // The lookup holds the first page only, so a page opened from My reviews stays decidable.
  const queueTruncated = Boolean(queue.data && queue.data.totalItems > queue.data.items.length)
  const queueItem = inReview ? (listed ?? (queueTruncated ? knownQueueItem : undefined)) : undefined
  const checkCoverage =
    !readOnly && inReview && org.role === 'OWNER' && !org.allowSelfApproval && Boolean(queue.data) && !queueItem
  const team = useProjectTeam(orgId, task.projectId, checkCoverage)
  const submitterId = history.data?.find((entry) => entry.action === 'SUBMITTED')?.actorId
  const nobodyCanApprove =
    checkCoverage &&
    Boolean(team.data && history.data) &&
    !hasEligibleApprover(team.data!, task.responsibleJobRoleId!, submitterId)
  const busy = reviewAction.isPending || dirty
  const runs = useTaskRuns(orgId, task.id)
  const agentWorking = isActive(runs.data?.[0])

  async function run(action: ReviewAction) {
    const trimmed = comment.trim()
    if (action === 'reject' && !trimmed) {
      setCommentError('Enter what needs to change.')
      return
    }
    setCommentError(null)
    setError(null)
    setStale(false)
    setWarning(null)
    const pr = pullRequest.data
    try {
      const updated = await reviewAction.mutateAsync({
        taskId: task.id,
        action,
        version: task.version,
        comment: action === 'approve' || action === 'reject' ? trimmed : undefined,
        headSha: action === 'approve' && pr?.state === 'OPEN' ? pr.headSha : undefined,
      })
      setWarning(updated.githubWarning ?? null)
      setComment('')
      onTaskChanged?.(updated)
    } catch (caught) {
      const detail = caught instanceof ApiError ? caught.problem.detail : undefined
      setStale(caught instanceof ApiError && caught.status === 409 && /changed by someone else/i.test(detail ?? ''))
      setError(detail ?? 'The review action didn’t finish. Check your connection and try again.')
      if (caught instanceof ApiError && caught.status === 409) void pullRequest.refetch()
    }
  }

  async function reload() {
    await onReload?.()
    setError(null)
    setStale(false)
  }

  return (
    <section aria-label="Review" className="mt-6 border-t border-border pt-5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-base font-semibold text-text-primary">Review</h3>
        {queueItem && (
          <span className="rounded bg-primary-dim px-2 py-0.5 text-xs text-text-primary">
            {reviewReason(queueItem.approvalBasis, queueItem.selfApproval)}
          </span>
        )}
      </div>

      {agentWorking && (
        <p className="mt-2 text-sm text-text-meta">
          An agent is working on this task. Review actions return when it ends.
        </p>
      )}

      {!readOnly && !agentWorking && (
        <>
          {dirty && <p className="mt-2 text-sm text-text-meta">Save your changes before using review actions.</p>}

          {nobodyCanApprove && (
            <div className="mt-3 rounded-md bg-warning-tint p-3 text-sm text-text-primary">
              <p>Nobody can approve this task while self-approval is off.</p>
              <div className="mt-2 flex flex-wrap gap-4">
                <Link to={`/orgs/${orgId}/projects/${task.projectId}/team`}>Add a reviewer</Link>
                <Link to={`/orgs/${orgId}/team`}>Change self-approval</Link>
              </div>
            </div>
          )}

          {(queueItem || comment) && (
            <div className="mt-3 flex flex-col gap-1.5">
              <label htmlFor={commentId} className="text-sm font-medium text-text-primary">
                Review comment
              </label>
              <textarea
                id={commentId}
                maxLength={2000}
                readOnly={!queueItem}
                className="min-h-20 w-full resize-y rounded-md border border-border bg-surface-low px-3 py-2 text-sm text-text-primary aria-invalid:border-error"
                placeholder="Required when rejecting"
                value={comment}
                aria-invalid={commentError ? true : undefined}
                aria-describedby={commentError ? `${commentId}-error` : undefined}
                onChange={(event) => {
                  setComment(event.target.value)
                  setCommentError(null)
                }}
              />
              {commentError && (
                <p id={`${commentId}-error`} className="text-sm text-error-text">
                  {commentError}
                </p>
              )}
            </div>
          )}

          {warning && (
            <p role="status" className="mt-3 rounded-md bg-warning-tint p-3 text-sm text-text-primary">
              {warning}
            </p>
          )}
          {error && (
            <div role="alert" className="mt-3 rounded-md bg-error-tint p-3 text-sm text-error-text">
              <p>{error}</p>
              {stale && (
                <button
                  type="button"
                  className="mt-2 font-medium text-text-primary underline"
                  onClick={() => void reload()}
                >
                  Reload latest
                </button>
              )}
            </div>
          )}

          <div className="mt-3 flex flex-wrap justify-end gap-2">
            {['BACKLOG', 'TODO', 'IN_PROGRESS'].includes(task.status) && (
              <button type="button" disabled={busy} className={primaryButton} onClick={() => void run('submit')}>
                Submit for review
              </button>
            )}
            {(inReview || task.status === 'IN_TESTING') && (
              <button type="button" disabled={busy} className={quietButton} onClick={() => void run('withdraw')}>
                Withdraw
              </button>
            )}
            {queueItem && (
              <>
                <button type="button" disabled={busy} className={rejectButton} onClick={() => void run('reject')}>
                  Reject
                </button>
                <button type="button" disabled={busy} className={primaryButton} onClick={() => void run('approve')}>
                  Approve
                </button>
              </>
            )}
            {task.status === 'DONE' && (
              <button type="button" disabled={busy} className={quietButton} onClick={() => void run('reopen')}>
                Reopen
              </button>
            )}
          </div>
        </>
      )}

      {history.data && history.data.length > 0 && (
        <ol className="mt-4 flex flex-col gap-3 border-l-2 border-surface-bright pl-3">
          {history.data.map((entry) => (
            <li key={entry.id} className="text-sm">
              <p className="text-text-primary">
                {entry.actorName ?? 'Former member'} {ACTION_VERBS[entry.action]}
                {entry.agentRun && ` work by ${entry.agentRun.agentName} (${entry.agentRun.model})`}
              </p>
              <p className="font-mono text-xs text-text-meta">
                <time dateTime={entry.createdAt}>{timeFormat.format(new Date(entry.createdAt))}</time>
              </p>
              {(entry.selfApproved || entry.approvalBasis === 'OWNER_FALLBACK') && (
                <p className="mt-1 text-xs text-warning">
                  {entry.selfApproved ? 'Self-approved' : 'Owner fallback'}
                </p>
              )}
              {entry.comment && <p className="mt-1 break-words whitespace-pre-wrap">{entry.comment}</p>}
            </li>
          ))}
        </ol>
      )}
    </section>
  )
}
