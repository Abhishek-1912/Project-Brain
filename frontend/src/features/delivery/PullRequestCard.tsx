import type { TaskStatus } from '../tasks/useTasks'
import { usePullRequest, type TaskPullRequest } from './useDelivery'

/** What the pull request is waiting for, in the words a person uses. */
function stateLabel(pr: TaskPullRequest, taskStatus: TaskStatus, running: boolean) {
  if (pr.state === 'MERGED') return 'Merged'
  if (pr.state === 'CLOSED') return 'Closed without merge'
  if (pr.approvedSha) return 'Approved, waiting for merge'
  if (running || taskStatus !== 'IN_REVIEW') return 'Draft'
  return 'Ready for review'
}

export function PullRequestCard({ orgId, taskId, taskStatus, running }: {
  orgId: string
  taskId: string
  taskStatus: TaskStatus
  running: boolean
}) {
  const pr = usePullRequest(orgId, taskId, running)
  if (!pr.data) return null
  return (
    <section aria-label="Pull request" className="mt-3 rounded-md border border-border bg-surface-low p-3 text-sm">
      <div className="flex flex-wrap items-center gap-2">
        <a href={pr.data.url} target="_blank" rel="noreferrer" className="font-medium text-primary underline">
          {`Pull request #${pr.data.number}`}
        </a>
        <span className="rounded bg-primary-dim px-2 py-0.5 text-xs text-text-primary">
          {stateLabel(pr.data, taskStatus, running)}
        </span>
      </div>
      <p className="mt-1 font-mono text-xs break-all text-text-meta">{pr.data.branch}</p>
    </section>
  )
}
