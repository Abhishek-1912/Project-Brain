import { useState } from 'react'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { useJobRoles } from '../team/useProjectTeam'
import { AgentForm } from './AgentForm'
import { AgentVersionHistory } from './AgentVersionHistory'
import { OUTPUT_KINDS, failureText, useAgents, useAiModels, useSaveAgent, type Agent } from './useAgents'

type Panel = { kind: 'new' } | { kind: 'edit'; agent: Agent } | { kind: 'history'; agent: Agent }

export function AgentsPage() {
  const { org, can } = useCurrentOrg()
  const agents = useAgents(org.id)
  const models = useAiModels(org.id)
  const jobRoles = useJobRoles(org.id)
  const save = useSaveAgent(org.id)
  const [panel, setPanel] = useState<Panel | null>(null)
  const close = () => setPanel(null)
  // Owners and Admins, who also manage projects.
  const canManage = can('MANAGE_PROJECTS')

  return (
    <section>
      <div className="mb-2 flex min-h-9 flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-semibold text-text-primary">Agents</h2>
        {canManage && (
          <button type="button" className={primaryButton} disabled={!models.data} onClick={() => setPanel({ kind: 'new' })}>
            New agent
          </button>
        )}
      </div>
      <p className="mb-5 max-w-prose text-sm leading-6">
        An agent does the work of one job role on a task you run it on. It only reads the project, and a person with that
        job role reviews what it hands in.
      </p>
      {save.isError && (
        <p role="alert" className="mb-3 text-sm text-error-text">
          {failureText(save.error, 'The agent wasn’t changed. Check your connection, then try again.')}
        </p>
      )}
      {agents.isPending ? (
        <LoadingState label="Loading agents" />
      ) : !agents.data ? (
        <InlineAlert title="Agents didn’t load" description="Check your connection, then try again." />
      ) : (
        <ul className="divide-y divide-border border-y border-border">
          {agents.data.map((agent) => {
            const model = models.data?.find(
              (candidate) =>
                candidate.provider === agent.currentVersion.provider &&
                candidate.model === agent.currentVersion.model,
            )
            const role = jobRoles.data?.find((candidate) => candidate.id === agent.approverJobRoleId)
            return (
              <li key={agent.id} className="flex flex-wrap items-center justify-between gap-3 py-3">
                <div className="min-w-0">
                  <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
                    <span className="font-medium break-words text-text-primary">{agent.name}</span>
                    <span className="text-xs text-text-meta">{agent.isStandard ? 'Standard' : 'Custom'}</span>
                    {!agent.active && (
                      <span className="rounded bg-surface-high px-1.5 py-0.5 text-xs text-text-meta">Inactive</span>
                    )}
                  </div>
                  <p className="mt-0.5 text-xs text-text-meta">
                    Approved by {role?.name ?? '…'}, {model?.displayName ?? agent.currentVersion.model},{' '}
                    {OUTPUT_KINDS[agent.currentVersion.outputKind]}, version {agent.currentVersion.version}
                  </p>
                  {agent.description && <p className="mt-0.5 text-sm break-words">{agent.description}</p>}
                </div>
                <div className="flex flex-wrap gap-2">
                  <button
                    type="button"
                    className={quietButton}
                    aria-label={`History of ${agent.name}`}
                    onClick={() => setPanel({ kind: 'history', agent })}
                  >
                    History
                  </button>
                  {canManage && (
                    <>
                      <button
                        type="button"
                        className={quietButton}
                        aria-label={`Edit ${agent.name}`}
                        disabled={!models.data}
                        onClick={() => setPanel({ kind: 'edit', agent })}
                      >
                        Edit
                      </button>
                      <button
                        type="button"
                        className={quietButton}
                        aria-label={`${agent.active ? 'Deactivate' : 'Activate'} ${agent.name}`}
                        disabled={save.isPending}
                        onClick={() => save.mutate({ agentId: agent.id, patch: { active: !agent.active } })}
                      >
                        {agent.active ? 'Deactivate' : 'Activate'}
                      </button>
                    </>
                  )}
                </div>
              </li>
            )
          })}
        </ul>
      )}
      {(panel?.kind === 'new' || panel?.kind === 'edit') && models.data && (
        <AgentForm
          orgId={org.id}
          agent={panel.kind === 'edit' ? panel.agent : undefined}
          models={models.data}
          onClose={close}
        />
      )}
      {panel?.kind === 'history' && <AgentVersionHistory orgId={org.id} agent={panel.agent} onClose={close} />}
    </section>
  )
}
