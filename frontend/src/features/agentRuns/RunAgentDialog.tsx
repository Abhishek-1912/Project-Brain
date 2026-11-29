import { useState } from 'react'
import { Dialog } from '../../components/Dialog'
import { OUTPUT_KINDS, failureText, useAgents, type OutputKind } from '../agents/useAgents'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { useUsage } from '../usage/useUsage'
import { useStartRun } from './useAgentRuns'

interface RunAgentDialogProps {
  orgId: string
  taskId: string
  jobRoleId: string
  outputKind: OutputKind
  onStarted(): void
  onClose(): void
}

export function RunAgentDialog({ orgId, taskId, jobRoleId, outputKind, onStarted, onClose }: RunAgentDialogProps) {
  const { can } = useCurrentOrg()
  const agents = useAgents(orgId)
  const budget = useUsage(orgId, can('VIEW_AUDIT'))
  const start = useStartRun(orgId, taskId)
  const [chosen, setChosen] = useState<string | null>(null)
  const forRole = (agents.data ?? []).filter((agent) => agent.active && agent.approverJobRoleId === jobRoleId)
  // The standard agent that produces what the contract asks for, then any that does.
  const fits = forRole.filter((agent) => agent.currentVersion.outputKind === outputKind)
  const preferred = fits.find((agent) => agent.isStandard) ?? fits[0] ?? forRole[0]
  const agent = forRole.find((candidate) => candidate.id === chosen) ?? preferred
  const mismatch = agent && agent.currentVersion.outputKind !== outputKind
  const blocked = Boolean(budget.data?.blocked)

  return (
    <Dialog title="Run agent" onClose={onClose}>
      {agents.data && forRole.length === 0 ? (
        <p className="mt-3 text-sm">No active agent works for this task’s job role.</p>
      ) : (
        <div className="mt-4 flex flex-col gap-3 text-sm">
          <div className="flex flex-col gap-1.5">
            <label htmlFor="run-agent" className="font-medium text-text-primary">
              Agent
            </label>
            {agent && (
              <select
                id="run-agent"
                className="w-full rounded-md border border-border bg-surface-low px-3 py-2 text-text-primary"
                value={agent.id}
                onChange={(event) => setChosen(event.target.value)}
              >
                {forRole.map((candidate) => (
                  <option key={candidate.id} value={candidate.id}>
                    {candidate.name}
                  </option>
                ))}
              </select>
            )}
          </div>
          {agent && (
            <p>
              Uses {agent.currentVersion.model}. Stops at{' '}
              {agent.currentVersion.maxTokensPerRun.toLocaleString('en-US')} tokens and $
              {agent.currentVersion.maxCostUsdPerRun.toFixed(2)}.
            </p>
          )}
          {mismatch && (
            <p className="text-warning">
              This agent produces {OUTPUT_KINDS[agent.currentVersion.outputKind].toLowerCase()}, but the contract asks
              for {OUTPUT_KINDS[outputKind].toLowerCase()}.
            </p>
          )}
          {budget.data?.warning && (
            <p className="rounded-md bg-warning-tint p-3 text-text-primary">
              {blocked
                ? 'The monthly AI budget is used up. The Owner can raise it on the Usage page.'
                : 'The monthly AI budget is nearly used up.'}
            </p>
          )}
        </div>
      )}
      {start.isError && (
        <p role="alert" className="mt-3 text-sm text-error-text">
          {failureText(start.error, 'The run didn’t start. Check your connection, then try again.')}
        </p>
      )}
      <div className="mt-5 flex justify-end gap-3">
        <button type="button" className={quietButton} onClick={onClose}>
          Cancel
        </button>
        <button
          type="button"
          className={primaryButton}
          disabled={!agent || Boolean(mismatch) || blocked || start.isPending}
          onClick={() => start.mutate(agent!.id, { onSuccess: onStarted })}
        >
          Start run
        </button>
      </div>
    </Dialog>
  )
}
