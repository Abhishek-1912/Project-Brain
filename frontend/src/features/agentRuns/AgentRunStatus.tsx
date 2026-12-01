import { useState } from 'react'
import { CodingSubmission } from '../delivery/CodingSubmission'
import { PullRequestCard } from '../delivery/PullRequestCard'
import { useStopRun } from '../delivery/useDelivery'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import type { Task } from '../tasks/useTasks'
import { RunAgentDialog } from './RunAgentDialog'
import { SubmissionView } from './SubmissionView'
import { zipName } from './zipFiles'
import {
  RUN_STATUS,
  isActive,
  useAgentRun,
  useContract,
  useTaskRuns,
  useWhenRunEnds,
  type AgentRun,
} from './useAgentRuns'

const timeFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })

function usage(run: AgentRun) {
  return `${(run.inputTokens + run.outputTokens).toLocaleString('en-US')} tokens, $${run.costUsd.toFixed(4)}`
}

interface AgentRunStatusProps {
  orgId: string
  task: Task
  canRun: boolean
  /** Unsaved changes in the task form, which a run would not see. */
  dirty?: boolean
  onTaskChanged?(): void
}

export function AgentRunStatus({ orgId, task, canRun, dirty = false, onTaskChanged }: AgentRunStatusProps) {
  const runs = useTaskRuns(orgId, task.id)
  const contract = useContract(orgId, task.id)
  const latest = runs.data?.[0]
  const detail = useAgentRun(orgId, latest)
  // Earlier work stays readable, for example after a rejection while the next run goes on.
  const finished = runs.data?.find((run) => run.status === 'SUCCEEDED')
  const work = useAgentRun(orgId, finished && finished.id !== latest?.id ? finished : undefined)
  const submitted = finished?.id === latest?.id ? detail.data : work.data
  const [starting, setStarting] = useState(false)
  const stop = useStopRun(orgId, task.id)
  const coding = contract.data?.outputKind === 'CODE_CHANGE' || latest?.submission?.outputKind === 'CODE_CHANGE'
  useWhenRunEnds(latest, () => onTaskChanged?.())

  const runnable =
    canRun &&
    Boolean(task.responsibleJobRoleId) &&
    ['BACKLOG', 'TODO', 'IN_PROGRESS'].includes(task.status) &&
    Boolean(contract.data) &&
    runs.isSuccess &&
    !isActive(latest)
  const shown = detail.data?.id === latest?.id ? detail.data : latest

  return (
    <section aria-label="Agent" className="mt-6 border-t border-border pt-5">
      <h3 className="text-base font-semibold text-text-primary">Agent</h3>
      {runs.isError && <p className="mt-2 text-sm text-text-meta">Agent runs didn’t load.</p>}
      {runs.isSuccess && !latest && <p className="mt-2 text-sm text-text-meta">No agent has run on this task.</p>}
      {shown && (
        <div className="mt-2 text-sm" aria-live="polite">
          <p className="text-text-primary">
            {shown.agentName}{shown.mode === 'QA' && ' (QA run)'}: {RUN_STATUS[shown.status]}
          </p>
          <p className="font-mono text-xs text-text-meta">
            {timeFormat.format(new Date(shown.createdAt))}, {shown.model}, {usage(shown)}
          </p>
          {shown.reason && <p className="mt-2 break-words whitespace-pre-wrap">{shown.reason}</p>}
          {!shown.reason && shown.errorCode && <p className="mt-2">Reason code: {shown.errorCode}</p>}
          {!!shown.steps?.length && (
            <details className="mt-2" open={isActive(shown)}>
              <summary>
                {shown.steps.length} {shown.steps.length === 1 ? 'step' : 'steps'}
              </summary>
              <ol className="mt-1 list-decimal pl-5 font-mono text-xs">
                {shown.steps.map((step) => (
                  <li key={step.step} className="break-words">
                    {step.summary ? (
                      step.link ? (
                        <a href={step.link} target="_blank" rel="noreferrer" className="underline">
                          {step.summary}
                        </a>
                      ) : (
                        step.summary
                      )
                    ) : step.kind === 'MODEL' ? (
                      'model'
                    ) : (
                      step.toolName
                    )}
                    {step.outcome !== 'OK' && ` (${step.outcome.toLowerCase()})`}
                  </li>
                ))}
              </ol>
            </details>
          )}
        </div>
      )}
      {coding && <PullRequestCard orgId={orgId} taskId={task.id} taskStatus={task.status} running={isActive(latest)} />}
      {canRun && coding && latest && isActive(latest) && (
        <button type="button" className={`${quietButton} mt-3`} disabled={stop.isPending}
          onClick={() => stop.mutate(latest.id)}>
          Stop agent
        </button>
      )}
      {runnable && (
        <button type="button" className={`${primaryButton} mt-3`} disabled={dirty} onClick={() => setStarting(true)}>
          Run agent
        </button>
      )}
      {runnable && dirty && <p className="mt-2 text-xs text-text-meta">Save your changes before running an agent.</p>}
      {submitted?.submission?.outputKind === 'CODE_CHANGE' && (
        <CodingSubmission key={submitted.id} submission={submitted.submission} />
      )}
      {submitted?.submission && submitted.submission.outputKind !== 'CODE_CHANGE' && (
        <SubmissionView key={submitted.id} submission={submitted.submission} zip={zipName(task.id, submitted.id)} />
      )}
      {starting && contract.data && (
        <RunAgentDialog
          orgId={orgId}
          taskId={task.id}
          jobRoleId={task.responsibleJobRoleId!}
          outputKind={contract.data.outputKind}
          onStarted={() => {
            setStarting(false)
            onTaskChanged?.()
          }}
          onClose={() => setStarting(false)}
        />
      )}
    </section>
  )
}
