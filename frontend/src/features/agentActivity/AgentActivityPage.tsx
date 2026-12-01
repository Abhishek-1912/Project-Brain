import { Link } from 'react-router-dom'
import { EmptyState } from '../../components/EmptyState'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { RUN_STATUS } from '../agentRuns/useAgentRuns'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useAgentActivity, type AgentActivity } from './useAgentActivity'

const timeFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })

function stepText(row: AgentActivity) {
  if (row.status === 'QUEUED') return 'Waiting to start'
  const step = row.currentStep
  if (!step) return 'Starting'
  const what = step.summary ?? (step.kind === 'MODEL' ? 'model' : step.toolName)
  return `Step ${step.step} of ${row.maxSteps}: ${what}`
}

export function AgentActivityPage() {
  const { org } = useCurrentOrg()
  const activity = useAgentActivity(org.id)

  return (
    <section>
      <h2 className="text-lg font-semibold text-text-primary">Agent activity</h2>
      <p className="mt-1 mb-4 text-sm">
        Agents working now, and runs waiting for more information. The step shown is the latest one finished.
      </p>
      {activity.isPending ? (
        <LoadingState label="Loading activity" />
      ) : !activity.data ? (
        <InlineAlert title="Activity didn’t load" description="Check your connection, then try again." />
      ) : activity.data.length === 0 ? (
        <EmptyState title="No agents are working right now." description="Start one from a task with a contract." />
      ) : (
        <div className="overflow-x-auto rounded-lg border border-border bg-surface">
          <table className="w-full text-left text-sm">
            <thead className="border-b border-border text-xs text-text-meta">
              <tr>
                {['Agent', 'Task', 'Project', 'Current step', 'Cost so far', 'Started', 'Status'].map((heading) => (
                  <th key={heading} scope="col" className="px-4 py-2.5 font-medium">
                    {heading}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {activity.data.map((row) => (
                <tr key={row.runId} className="border-b border-hairline last:border-b-0">
                  <td className="px-4 py-3 whitespace-nowrap text-text-primary">
                    {row.agentName}
                    {row.mode === 'QA' && <span className="block text-xs text-text-meta">QA run</span>}
                  </td>
                  <td className="max-w-xs px-4 py-3 break-words">
                    <Link to={`/orgs/${org.id}/projects/${row.projectId}?task=${row.taskId}`}>{row.taskTitle}</Link>
                  </td>
                  <td className="max-w-xs px-4 py-3 break-words">{row.projectName}</td>
                  <td className="max-w-xs px-4 py-3 break-words">
                    {stepText(row)}
                    {row.pullRequestUrl && (
                      <a href={row.pullRequestUrl} target="_blank" rel="noreferrer" className="ml-2 underline">
                        Pull request
                      </a>
                    )}
                  </td>
                  <td className="px-4 py-3 font-mono text-xs whitespace-nowrap">${row.costUsd.toFixed(4)}</td>
                  <td className="px-4 py-3 font-mono text-xs whitespace-nowrap text-text-meta">
                    {row.startedAt ? timeFormat.format(new Date(row.startedAt)) : 'Not yet'}
                  </td>
                  <td className="px-4 py-3 whitespace-nowrap">
                    <span>{RUN_STATUS[row.status]}</span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}
