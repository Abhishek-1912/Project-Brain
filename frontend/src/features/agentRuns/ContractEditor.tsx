import { useState, type FormEvent } from 'react'
import { Dialog } from '../../components/Dialog'
import { OUTPUT_KINDS, failureText, type OutputKind } from '../agents/useAgents'
import { useRepository } from '../delivery/useDelivery'
import { useKnowledgeNotes } from '../knowledge/useKnowledge'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { useSaveContract, type TaskContractInput } from './useAgentRuns'

const fieldClass = 'w-full rounded-md border border-border bg-surface-low px-3 py-2 text-sm text-text-primary'

const SECTIONS = { overview: 'Overview', 'data-model': 'Data model', 'api-design': 'API design' } as const

type Section = keyof typeof SECTIONS

const lines = (text: string) =>
  text
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)

interface ContractEditorProps {
  orgId: string
  projectId: string
  taskId: string
  start?: TaskContractInput
  onClose(): void
}

export function ContractEditor({ orgId, projectId, taskId, start, onClose }: ContractEditorProps) {
  const save = useSaveContract(orgId, taskId)
  const notes = useKnowledgeNotes(orgId, projectId).data?.items ?? []
  const repositoryLinked = useRepository(orgId, projectId).data?.linked ?? false
  const [goal, setGoal] = useState(start?.goal ?? '')
  const [criteria, setCriteria] = useState(start?.acceptanceCriteria.join('\n') ?? '')
  const [outputKind, setOutputKind] = useState<OutputKind>(start?.outputKind ?? 'DOCUMENT')
  const [sections, setSections] = useState<Section[]>(start?.inputs?.architectureSections ?? [])
  const [storyIds, setStoryIds] = useState<string[]>(start?.inputs?.storyIds ?? [])
  const [noteIds, setNoteIds] = useState<string[]>(start?.inputs?.noteIds ?? [])
  const [searches, setSearches] = useState(start?.inputs?.searches?.join('\n') ?? '')
  const [error, setError] = useState<string | null>(null)

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!goal.trim() || lines(criteria).length === 0) {
      setError('Enter a goal and at least one acceptance criterion.')
      return
    }
    setError(null)
    try {
      await save.mutateAsync({
        goal: goal.trim(),
        acceptanceCriteria: lines(criteria),
        inputs: { storyIds, architectureSections: sections, noteIds, searches: lines(searches) },
        outputKind,
      })
      onClose()
    } catch (failure) {
      setError(failureText(failure, 'The contract wasn’t saved. Check your connection, then try again.'))
    }
  }

  const area = (id: string, label: string, value: string, rows: number, set: (value: string) => void) => (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-sm font-medium text-text-primary">
        {label}
      </label>
      <textarea id={id} rows={rows} className={fieldClass} value={value} onChange={(event) => set(event.target.value)} />
    </div>
  )

  const checkbox = (key: string, label: string, checked: boolean, change: (on: boolean) => void) => (
    <label key={key} className="flex items-center gap-2 text-sm">
      <input type="checkbox" checked={checked} onChange={(event) => change(event.target.checked)} />
      {label}
    </label>
  )

  return (
    <Dialog title="Task contract" placement="side" onClose={onClose}>
      <p className="mt-2 text-sm leading-6">Saving is your sign-off. The agent works to exactly this.</p>
      <form className="mt-4 flex flex-col gap-4" noValidate onSubmit={submit}>
        {area('contract-goal', 'Goal', goal, 3, setGoal)}
        {area('contract-criteria', 'Acceptance criteria, one per line', criteria, 6, setCriteria)}
        <div className="flex flex-col gap-1.5">
          <label htmlFor="contract-output" className="text-sm font-medium text-text-primary">
            Expected output
          </label>
          <select
            id="contract-output"
            className={fieldClass}
            value={outputKind}
            onChange={(event) => setOutputKind(event.target.value as OutputKind)}
          >
            {Object.entries(OUTPUT_KINDS).map(([value, label]) => (
              <option key={value} value={value} disabled={value === 'CODE_CHANGE' && !repositoryLinked}>
                {label}
              </option>
            ))}
          </select>
          {!repositoryLinked && (
            <p className="text-xs text-text-meta">Link a GitHub repository to this project to choose Code change.</p>
          )}
        </div>
        <fieldset className="flex flex-col gap-1.5">
          <legend className="text-sm font-medium text-text-primary">Architecture to read</legend>
          {(Object.keys(SECTIONS) as Section[]).map((section) =>
            checkbox(section, SECTIONS[section], sections.includes(section), (on) =>
              setSections((current) =>
                (Object.keys(SECTIONS) as Section[]).filter((other) =>
                  other === section ? on : current.includes(other),
                ),
              ),
            ),
          )}
        </fieldset>
        {(start?.inputs?.storyIds?.length ?? 0) > 0 && (
          <fieldset className="flex flex-col gap-1.5">
            <legend className="text-sm font-medium text-text-primary">Linked stories</legend>
            {start!.inputs!.storyIds!.map((id, index) =>
              checkbox(id, `Linked story ${index + 1}`, storyIds.includes(id), (on) =>
                setStoryIds((current) => (on ? [...current, id] : current.filter((other) => other !== id))),
              ),
            )}
          </fieldset>
        )}
        {notes.length > 0 && (
          <fieldset className="flex flex-col gap-1.5">
            <legend className="text-sm font-medium text-text-primary">Notes to read</legend>
            {notes.map((note) =>
              checkbox(note.id, note.title, noteIds.includes(note.id), (on) =>
                setNoteIds((current) => (on ? [...current, note.id] : current.filter((other) => other !== note.id))),
              ),
            )}
          </fieldset>
        )}
        {area('contract-searches', 'Knowledge searches, one per line', searches, 3, setSearches)}
        {error && (
          <p role="alert" className="text-sm text-error-text">
            {error}
          </p>
        )}
        <div className="flex justify-end gap-3">
          <button type="button" className={quietButton} onClick={onClose}>
            Cancel
          </button>
          <button type="submit" className={primaryButton} disabled={save.isPending}>
            Save contract
          </button>
        </div>
      </form>
    </Dialog>
  )
}
