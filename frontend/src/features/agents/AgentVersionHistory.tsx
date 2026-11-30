import { Dialog } from '../../components/Dialog'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { quietButton } from '../requirements/TestModeBanner'
import { AGENT_TOOLS, OUTPUT_KINDS, useAgentVersions, type Agent } from './useAgents'

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })

export function AgentVersionHistory({ orgId, agent, onClose }: { orgId: string; agent: Agent; onClose(): void }) {
  const versions = useAgentVersions(orgId, agent.id)

  return (
    <Dialog title={`History of ${agent.name}`} onClose={onClose} placement="side">
      {versions.isPending ? (
        <LoadingState label="Loading versions" />
      ) : !versions.data ? (
        <InlineAlert title="Versions didn’t load" description="Check your connection, then try again." />
      ) : (
        <ol className="mt-4 divide-y divide-border border-y border-border">
          {versions.data.map((version) => (
            <li key={version.id} className="py-3">
              <p className="font-medium text-text-primary">Version {version.version}</p>
              <p className="text-xs text-text-meta">
                {dateFormat.format(new Date(version.createdAt))}, {version.model}, {OUTPUT_KINDS[version.outputKind]},{' '}
                {version.maxTokensPerRun} tokens, ${version.maxCostUsdPerRun}, {version.maxSteps} steps
              </p>
              <p className="text-xs text-text-meta">
                Tools: {version.allowedTools.map((tool) => AGENT_TOOLS[tool]).join(', ') || 'none'}
              </p>
              <details className="mt-1 text-sm">
                <summary>Role prompt and playbook</summary>
                <p className="mt-2 whitespace-pre-wrap">{version.rolePrompt}</p>
                <p className="mt-2 whitespace-pre-wrap">{version.playbook}</p>
              </details>
            </li>
          ))}
        </ol>
      )}
      <div className="mt-5 flex justify-end">
        <button type="button" className={quietButton} onClick={onClose}>
          Close
        </button>
      </div>
    </Dialog>
  )
}
