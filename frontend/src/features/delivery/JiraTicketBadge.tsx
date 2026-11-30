import { quietButton } from '../requirements/TestModeBanner'
import { useRetryJira, useTaskJira } from './useDelivery'

export function JiraTicketBadge({ orgId, taskId, canEdit }: { orgId: string; taskId: string; canEdit: boolean }) {
  const jira = useTaskJira(orgId, taskId)
  const retry = useRetryJira(orgId, taskId)
  if (!jira.data) return null
  return (
    <div className="mt-3 text-sm">
      <span className="text-text-meta">Jira: </span>
      {jira.data.url ? (
        <a href={jira.data.url} target="_blank" rel="noreferrer" className="text-primary underline">
          {jira.data.key}
        </a>
      ) : (
        <span>{jira.data.key}</span>
      )}
      {jira.data.lastError && (
        <div className="mt-1 flex flex-wrap items-center gap-2">
          <span className="text-warning">{jira.data.lastError}</span>
          {canEdit && (
            <button type="button" className={quietButton} disabled={retry.isPending} onClick={() => retry.mutate()}>
              Retry Jira
            </button>
          )}
        </div>
      )}
    </div>
  )
}
