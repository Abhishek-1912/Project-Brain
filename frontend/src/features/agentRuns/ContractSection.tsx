import { useState } from 'react'
import { OUTPUT_KINDS, failureText } from '../agents/useAgents'
import { quietButton } from '../requirements/TestModeBanner'
import type { Task } from '../tasks/useTasks'
import { ContractEditor } from './ContractEditor'
import {
  useContract,
  useContractVersions,
  useDraftContract,
  type TaskContract,
  type TaskContractInput,
} from './useAgentRuns'

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })

function editable(contract: TaskContract): TaskContractInput {
  const { goal, acceptanceCriteria, inputs, outputKind } = contract
  return { goal, acceptanceCriteria, inputs, outputKind }
}

function linked(contract: TaskContract) {
  const { storyIds, architectureSections, noteIds, searches } = contract.inputs
  const count = (items: unknown[] | undefined, one: string, many: string) =>
    items?.length ? `${items.length} ${items.length === 1 ? one : many}` : null
  return [
    count(storyIds, 'story', 'stories'),
    count(architectureSections, 'architecture section', 'architecture sections'),
    count(noteIds, 'note', 'notes'),
    count(searches, 'search', 'searches'),
  ]
    .filter(Boolean)
    .join(', ')
}

export function ContractSection({ orgId, task, canEdit }: { orgId: string; task: Task; canEdit: boolean }) {
  const contract = useContract(orgId, task.id)
  const draft = useDraftContract(orgId, task.id)
  const [editing, setEditing] = useState<{ start?: TaskContractInput } | null>(null)
  const [showVersions, setShowVersions] = useState(false)
  const versions = useContractVersions(orgId, task.id, showVersions)
  const current = contract.data

  return (
    <section aria-label="Contract" className="mt-6 border-t border-border pt-5">
      <h3 className="text-base font-semibold text-text-primary">Contract</h3>
      {contract.isError && <p className="mt-2 text-sm text-text-meta">The contract didn’t load.</p>}
      {current === null && (
        <p className="mt-2 text-sm">No contract yet. Add a contract first to run an agent on this task.</p>
      )}
      {current && (
        <div className="mt-2 text-sm">
          <p className="break-words whitespace-pre-wrap text-text-primary">{current.goal}</p>
          <ul className="mt-2 list-disc pl-5">
            {current.acceptanceCriteria.map((criterion, index) => (
              <li key={index} className="break-words">
                {criterion}
              </li>
            ))}
          </ul>
          <p className="mt-2 text-xs text-text-meta">
            Expects {OUTPUT_KINDS[current.outputKind].toLowerCase()}, version {current.version}
            {linked(current) && `, reads ${linked(current)}`}
          </p>
        </div>
      )}
      {draft.isError && (
        <p role="alert" className="mt-2 text-sm text-error-text">
          {failureText(draft.error, 'No draft was made. Check your connection, then try again.')}
        </p>
      )}
      <div className="mt-3 flex flex-wrap gap-2">
        {canEdit && contract.isSuccess && (
          <>
            <button
              type="button"
              className={quietButton}
              onClick={() => setEditing({ start: current ? editable(current) : undefined })}
            >
              {current ? 'Edit contract' : 'Add contract'}
            </button>
            <button
              type="button"
              className={quietButton}
              disabled={draft.isPending || !task.responsibleJobRoleId}
              onClick={() => draft.mutate(undefined, { onSuccess: (start) => setEditing({ start }) })}
            >
              {draft.isPending ? 'Drafting…' : 'Draft contract'}
            </button>
          </>
        )}
        {current && current.version > 1 && (
          <button type="button" className={quietButton} onClick={() => setShowVersions((shown) => !shown)}>
            {showVersions ? 'Hide versions' : 'Show versions'}
          </button>
        )}
      </div>
      {showVersions && versions.data && (
        <ol className="mt-3 flex flex-col gap-2 border-l-2 border-surface-bright pl-3 text-sm">
          {versions.data.map((version) => (
            <li key={version.id}>
              <p className="text-text-primary">Version {version.version}</p>
              <p className="font-mono text-xs text-text-meta">{dateFormat.format(new Date(version.createdAt))}</p>
              <p className="break-words">{version.goal}</p>
            </li>
          ))}
        </ol>
      )}
      {editing && (
        <ContractEditor
          orgId={orgId}
          projectId={task.projectId}
          taskId={task.id}
          start={editing.start}
          onClose={() => setEditing(null)}
        />
      )}
    </section>
  )
}
