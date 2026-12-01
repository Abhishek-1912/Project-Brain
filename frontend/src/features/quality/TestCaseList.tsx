import { useState, type FormEvent } from 'react'
import type { CaseInput, CaseResult, TestCase, useTestingActions } from './useTesting'

const fieldClass =
  'w-full rounded-md border border-border bg-surface-low px-2 py-1.5 text-sm text-text-primary'
const smallButton =
  'rounded-md border border-border px-2 py-1 text-xs text-text-secondary hover:text-text-primary disabled:opacity-60 aria-pressed:border-primary aria-pressed:text-text-primary'

const RESULT_LABELS: Record<CaseResult, string> = {
  PENDING: 'Not tested',
  PASS: 'Pass',
  FAIL: 'Fail',
  SKIP: 'Skip',
}

const CHOICES: { result: CaseResult; label: string; past: string }[] = [
  { result: 'PASS', label: 'Pass', past: 'passed' },
  { result: 'FAIL', label: 'Fail', past: 'failed' },
  { result: 'SKIP', label: 'Skip', past: 'skipped' },
]

type Actions = ReturnType<typeof useTestingActions>

interface CaseListProps {
  cases: TestCase[]
  actions?: Actions
  /** Can add, edit, reorder and delete cases. */
  editable: boolean
  /** Can record results. */
  signer: boolean
  onError(error: unknown): void
}

function CaseForm({
  initial,
  saving,
  onSave,
  onCancel,
}: {
  initial?: TestCase
  saving: boolean
  onSave(body: CaseInput): void
  onCancel(): void
}) {
  const [title, setTitle] = useState(initial?.title ?? '')
  const [steps, setSteps] = useState(initial?.steps ?? '')
  const [expected, setExpected] = useState(initial?.expectedResult ?? '')

  function submit(event: FormEvent) {
    event.preventDefault()
    if (!title.trim()) return
    onSave({ title: title.trim(), steps: steps.trim() || null, expectedResult: expected.trim() || null })
  }

  return (
    <form className="mt-2 flex flex-col gap-2" onSubmit={submit}>
      <label className="text-xs font-medium text-text-primary">
        Case title
        <input className={fieldClass} maxLength={200} value={title} autoFocus
          onChange={(event) => setTitle(event.target.value)} />
      </label>
      <label className="text-xs font-medium text-text-primary">
        Steps
        <textarea className={`${fieldClass} min-h-16`} maxLength={4000} value={steps}
          onChange={(event) => setSteps(event.target.value)} />
      </label>
      <label className="text-xs font-medium text-text-primary">
        Expected result
        <textarea className={`${fieldClass} min-h-12`} maxLength={4000} value={expected}
          onChange={(event) => setExpected(event.target.value)} />
      </label>
      <div className="flex justify-end gap-2">
        <button type="button" className={smallButton} onClick={onCancel}>Cancel</button>
        <button type="submit" className={smallButton} disabled={saving || !title.trim()}>Save case</button>
      </div>
    </form>
  )
}

function CaseItem({
  item,
  index,
  count,
  actions,
  editable,
  signer,
  onError,
}: Omit<CaseListProps, 'cases'> & { item: TestCase; index: number; count: number }) {
  const [note, setNote] = useState(item.resultNote ?? '')
  const [editing, setEditing] = useState(false)
  const failed = { onError }

  if (editing && actions) {
    return (
      <li>
        <CaseForm
          initial={item}
          saving={actions.editCase.isPending}
          onCancel={() => setEditing(false)}
          onSave={(body) =>
            actions.editCase.mutate({ caseId: item.id, body }, { ...failed, onSuccess: () => setEditing(false) })
          }
        />
      </li>
    )
  }

  return (
    <li className="rounded-md border border-border p-2">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <p className="font-medium break-words text-text-primary">{item.title}</p>
        <span className="text-xs text-text-meta">{RESULT_LABELS[item.result]}</span>
      </div>
      {item.steps && <p className="mt-1 break-words whitespace-pre-wrap">{item.steps}</p>}
      {item.expectedResult && (
        <p className="mt-1 break-words whitespace-pre-wrap text-text-meta">Expected: {item.expectedResult}</p>
      )}
      {!signer && item.resultNote && (
        <p className="mt-1 break-words whitespace-pre-wrap">Note: {item.resultNote}</p>
      )}
      {signer && actions && (
        <div className="mt-2 flex flex-wrap items-center gap-2">
          <input
            aria-label={`Result note for ${item.title}`}
            placeholder="Note"
            className={`${fieldClass} min-w-40 flex-1`}
            maxLength={4000}
            value={note}
            onChange={(event) => setNote(event.target.value)}
          />
          {CHOICES.map((choice) => (
            <button
              key={choice.result}
              type="button"
              className={smallButton}
              aria-label={`Mark ${item.title} as ${choice.past}`}
              aria-pressed={item.result === choice.result}
              disabled={actions.setResult.isPending}
              onClick={() =>
                actions.setResult.mutate(
                  { caseId: item.id, result: choice.result, note: note.trim() || null },
                  failed,
                )
              }
            >
              {choice.label}
            </button>
          ))}
        </div>
      )}
      {editable && actions && (
        <div className="mt-2 flex flex-wrap gap-2">
          <button type="button" className={smallButton} aria-label={`Edit ${item.title}`}
            onClick={() => setEditing(true)}>Edit</button>
          <button type="button" className={smallButton} aria-label={`Delete ${item.title}`}
            disabled={actions.deleteCase.isPending}
            onClick={() => actions.deleteCase.mutate(item.id, failed)}>Delete</button>
          <button type="button" className={smallButton} aria-label={`Move ${item.title} up`} disabled={index === 0}
            onClick={() => actions.editCase.mutate({ caseId: item.id, body: { position: index - 1 } }, failed)}>
            Up
          </button>
          <button type="button" className={smallButton} aria-label={`Move ${item.title} down`}
            disabled={index === count - 1}
            onClick={() => actions.editCase.mutate({ caseId: item.id, body: { position: index + 1 } }, failed)}>
            Down
          </button>
        </div>
      )}
    </li>
  )
}

export function TestCaseList({ cases, actions, editable, signer, onError }: CaseListProps) {
  const [adding, setAdding] = useState(false)

  return (
    <>
      {cases.length === 0 && <p className="mt-2 text-text-meta">No test cases yet.</p>}
      <ol className="mt-2 flex flex-col gap-2">
        {cases.map((item, index) => (
          <CaseItem
            // The saved note is part of the key, so a note changed elsewhere replaces the typed one.
            key={`${item.id}:${item.resultNote ?? ''}`}
            item={item}
            index={index}
            count={cases.length}
            actions={actions}
            editable={editable}
            signer={signer}
            onError={onError}
          />
        ))}
      </ol>
      {editable && actions && !adding && cases.length < 50 && (
        <button type="button" className={`${smallButton} mt-2`} onClick={() => setAdding(true)}>
          Add test case
        </button>
      )}
      {editable && actions && adding && (
        <CaseForm
          saving={actions.addCase.isPending}
          onCancel={() => setAdding(false)}
          onSave={(body) => actions.addCase.mutate(body, { onError, onSuccess: () => setAdding(false) })}
        />
      )}
    </>
  )
}
