import { useState, type FormEvent } from 'react'
import { Dialog } from '../../components/Dialog'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { useJobRoles } from '../team/useProjectTeam'
import {
  AGENT_TOOLS,
  OUTPUT_KINDS,
  failureText,
  modelLabel,
  useCreateAgent,
  useSaveAgent,
  type Agent,
  type AgentTool,
  type AgentVersionInput,
  type AiModel,
  type OutputKind,
} from './useAgents'

const fieldClass = 'w-full rounded-md border border-border bg-surface-low px-3 py-2 text-text-primary'

const ALL_TOOLS = Object.keys(AGENT_TOOLS) as AgentTool[]

const modelValue = (model: { provider: string; model: string }) => `${model.provider}|${model.model}`

/** A custom agent's key comes from its name, so nobody has to invent one. */
function keyFor(name: string) {
  const code = name
    .toUpperCase()
    .replace(/[^A-Z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '')
    .slice(0, 40)
  return `CUSTOM_${code || 'AGENT'}`
}

function startingSetup(agent: Agent | undefined, models: AiModel[]): AgentVersionInput {
  if (agent) {
    const current = agent.currentVersion
    return {
      rolePrompt: current.rolePrompt,
      playbook: current.playbook,
      allowedTools: current.allowedTools,
      provider: current.provider,
      model: current.model,
      maxTokensPerRun: current.maxTokensPerRun,
      maxCostUsdPerRun: current.maxCostUsdPerRun,
      maxSteps: current.maxSteps,
      outputKind: current.outputKind,
      outputKinds: current.outputKinds ?? [current.outputKind],
    }
  }
  const model = models.find((candidate) => candidate.tier === 'CHEAP') ?? models[0]
  return {
    rolePrompt: '',
    playbook: '',
    allowedTools: ALL_TOOLS,
    provider: model?.provider ?? '',
    model: model?.model ?? '',
    maxTokensPerRun: 60000,
    maxCostUsdPerRun: 0.5,
    maxSteps: 20,
    outputKind: 'DOCUMENT',
    outputKinds: ['DOCUMENT'],
  }
}

interface AgentFormProps {
  orgId: string
  agent?: Agent
  models: AiModel[]
  onClose(): void
}

export function AgentForm({ orgId, agent, models, onClose }: AgentFormProps) {
  const jobRoles = useJobRoles(orgId)
  const create = useCreateAgent(orgId)
  const save = useSaveAgent(orgId)
  const [name, setName] = useState(agent?.name ?? '')
  const [description, setDescription] = useState(agent?.description ?? '')
  const [jobRoleId, setJobRoleId] = useState(agent?.approverJobRoleId ?? '')
  const [initial] = useState(() => startingSetup(agent, models))
  const [setup, setSetup] = useState(initial)
  const [error, setError] = useState<string | null>(null)

  const change = (patch: Partial<AgentVersionInput>) => setSetup((current) => ({ ...current, ...patch }))

  const choices = models.some((model) => modelValue(model) === modelValue(setup))
    ? models.map((model) => ({ value: modelValue(model), label: modelLabel(model) }))
    : [
        { value: modelValue(setup), label: `${setup.model} (no longer listed)` },
        ...models.map((model) => ({ value: modelValue(model), label: modelLabel(model) })),
      ]

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!name.trim() || !jobRoleId || !setup.rolePrompt.trim()) {
      setError('Enter a name, a job role and a role prompt.')
      return
    }
    setError(null)
    try {
      if (!agent) {
        await create.mutateAsync({
          key: keyFor(name),
          name: name.trim(),
          description: description.trim(),
          approverJobRoleId: jobRoleId,
          version: setup,
        })
      } else {
        const patch = {
          ...(name.trim() !== agent.name && { name: name.trim() }),
          ...(description.trim() !== agent.description && { description: description.trim() }),
          ...(jobRoleId !== agent.approverJobRoleId && { approverJobRoleId: jobRoleId }),
        }
        await save.mutateAsync({
          agentId: agent.id,
          version: JSON.stringify(setup) === JSON.stringify(initial) ? undefined : setup,
          patch: Object.keys(patch).length > 0 ? patch : undefined,
        })
      }
      onClose()
    } catch (failure) {
      setError(failureText(failure, 'The agent wasn’t saved. Check your connection, then try again.'))
    }
  }

  const numberField = (id: string, label: string, value: number | undefined, set: (value: number) => void) => (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-sm font-medium text-text-primary">
        {label}
      </label>
      <input
        id={id}
        type="number"
        step="any"
        className={fieldClass}
        value={value ?? ''}
        onChange={(event) => set(Number(event.target.value))}
      />
    </div>
  )

  const textArea = (id: string, label: string, value: string, rows: number, set: (value: string) => void) => (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-sm font-medium text-text-primary">
        {label}
      </label>
      <textarea id={id} rows={rows} className={fieldClass} value={value} onChange={(event) => set(event.target.value)} />
    </div>
  )

  return (
    <Dialog title={agent ? `Edit ${agent.name}` : 'New agent'} onClose={onClose} placement="side">
      <form className="mt-5 flex flex-col gap-4" noValidate onSubmit={submit}>
        <div className="flex flex-col gap-1.5">
          <label htmlFor="agent-name" className="text-sm font-medium text-text-primary">
            Name
          </label>
          <input
            id="agent-name"
            className={fieldClass}
            maxLength={80}
            value={name}
            onChange={(event) => setName(event.target.value)}
          />
        </div>
        {textArea('agent-description', 'Description', description, 2, setDescription)}
        <div className="flex flex-col gap-1.5">
          <label htmlFor="agent-role" className="text-sm font-medium text-text-primary">
            Approver job role
          </label>
          <select
            id="agent-role"
            className={fieldClass}
            value={jobRoleId}
            onChange={(event) => setJobRoleId(event.target.value)}
          >
            <option value="">Choose a job role</option>
            {jobRoles.data
              ?.filter((role) => role.active || role.id === jobRoleId)
              .map((role) => (
                <option key={role.id} value={role.id}>
                  {role.name}
                </option>
              ))}
          </select>
        </div>
        {textArea('agent-prompt', 'Role prompt', setup.rolePrompt, 6, (rolePrompt) => change({ rolePrompt }))}
        {textArea('agent-playbook', 'Playbook', setup.playbook ?? '', 8, (playbook) => change({ playbook }))}
        <fieldset className="flex flex-col gap-1.5">
          <legend className="text-sm font-medium text-text-primary">Allowed tools</legend>
          {ALL_TOOLS.map((tool) => (
            <label key={tool} className="flex items-center gap-2 text-sm">
              <input
                type="checkbox"
                value={tool}
                checked={setup.allowedTools.includes(tool)}
                onChange={(event) =>
                  change({
                    // Kept in the listed order, so an unchanged choice compares equal.
                    allowedTools: ALL_TOOLS.filter((other) =>
                      other === tool ? event.target.checked : setup.allowedTools.includes(other),
                    ),
                  })
                }
              />
              {AGENT_TOOLS[tool]}
            </label>
          ))}
          <p className="text-xs text-text-meta">Agents can only read. Their work reaches the project through review.</p>
        </fieldset>
        <div className="flex flex-col gap-1.5">
          <label htmlFor="agent-model" className="text-sm font-medium text-text-primary">
            Model
          </label>
          <select
            id="agent-model"
            className={fieldClass}
            value={modelValue(setup)}
            onChange={(event) => {
              const [provider, ...model] = event.target.value.split('|')
              change({ provider, model: model.join('|') })
            }}
          >
            {choices.map((choice) => (
              <option key={choice.value} value={choice.value}>
                {choice.label}
              </option>
            ))}
          </select>
        </div>
        <div className="flex flex-col gap-1.5">
          <label htmlFor="agent-output" className="text-sm font-medium text-text-primary">
            Output
          </label>
          <select
            id="agent-output"
            className={fieldClass}
            value={setup.outputKind}
            onChange={(event) => {
              const outputKind = event.target.value as OutputKind
              const kinds = setup.outputKinds ?? [setup.outputKind]
              change({ outputKind, outputKinds: kinds.includes(outputKind) ? kinds : [outputKind, ...kinds] })
            }}
          >
            {Object.entries(OUTPUT_KINDS).map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </div>
        <fieldset className="flex flex-col gap-1.5">
          <legend className="text-sm font-medium text-text-primary">Can also produce</legend>
          {(Object.keys(OUTPUT_KINDS) as OutputKind[]).map((kind) => {
            const kinds = setup.outputKinds ?? [setup.outputKind]
            return (
              <label key={kind} className="flex items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  value={kind}
                  checked={kinds.includes(kind)}
                  disabled={kind === setup.outputKind}
                  onChange={(event) =>
                    change({
                      outputKinds: (Object.keys(OUTPUT_KINDS) as OutputKind[]).filter((other) =>
                        other === kind ? event.target.checked : kinds.includes(other),
                      ),
                    })
                  }
                />
                {OUTPUT_KINDS[kind]}
              </label>
            )
          })}
        </fieldset>
        {numberField('agent-tokens', 'Token limit per run', setup.maxTokensPerRun, (maxTokensPerRun) =>
          change({ maxTokensPerRun }),
        )}
        {numberField('agent-cost', 'Cost limit per run (US dollars)', setup.maxCostUsdPerRun, (maxCostUsdPerRun) =>
          change({ maxCostUsdPerRun }),
        )}
        {numberField('agent-steps', 'Step limit', setup.maxSteps, (maxSteps) => change({ maxSteps }))}
        {error && (
          <p role="alert" className="text-sm text-error-text">
            {error}
          </p>
        )}
        <div className="mt-1 flex justify-end gap-3">
          <button type="button" className={quietButton} onClick={onClose}>
            Cancel
          </button>
          <button type="submit" className={primaryButton} disabled={create.isPending || save.isPending}>
            Save agent
          </button>
        </div>
      </form>
    </Dialog>
  )
}
