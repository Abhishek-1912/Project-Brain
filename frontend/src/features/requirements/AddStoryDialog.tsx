import { type FormEvent } from 'react'
import { ApiError } from '../../api/client'
import { Dialog } from '../../components/Dialog'
import { PRIORITY_LABELS, TASK_PRIORITIES } from '../tasks/useTasks'
import { useJobRoles } from '../team/useProjectTeam'
import { primaryButton, quietButton } from './TestModeBanner'
import { useAddStory, type Story } from './useRequirements'

const field = 'mt-1 w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-text-primary'
const TEXT_FIELDS = [
  ['title', 'Title', 200],
  ['asA', 'As a', 300],
  ['iWant', 'I want', 1000],
  ['soThat', 'So that', 1000],
] as const

export function AddStoryDialog({ orgId, documentId, onClose }: { orgId: string; documentId: string; onClose(): void }) {
  const add = useAddStory(orgId, documentId)
  const jobRoles = useJobRoles(orgId)

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const text = (name: string) => String(form.get(name) ?? '').trim()
    add.mutate(
      {
        title: text('title'),
        asA: text('asA'),
        iWant: text('iWant'),
        soThat: text('soThat'),
        acceptanceCriteria: text('criteria').split('\n').map((line) => line.trim()).filter(Boolean),
        priority: text('priority') as Story['priority'],
        jobRoleId: text('jobRoleId') || null,
        requirementCodes: text('codes').toUpperCase().split(/[\s,]+/).filter(Boolean),
      },
      { onSuccess: onClose },
    )
  }

  return (
    <Dialog title="Add a story" onClose={onClose}>
      <form className="mt-3 max-h-[70dvh] space-y-3 overflow-y-auto" onSubmit={submit}>
        {TEXT_FIELDS.map(([name, label, max]) => (
          <label key={name} className="block text-sm font-medium text-text-primary">
            {label}
            <input name={name} required maxLength={max} className={field} />
          </label>
        ))}
        <label className="block text-sm font-medium text-text-primary">
          Acceptance criteria, one per line
          <textarea name="criteria" required rows={3} className={field} />
        </label>
        <label className="block text-sm font-medium text-text-primary">
          Priority
          <select name="priority" defaultValue="MEDIUM" className={field}>
            {TASK_PRIORITIES.map((priority) => (
              <option key={priority} value={priority}>
                {PRIORITY_LABELS[priority]}
              </option>
            ))}
          </select>
        </label>
        <label className="block text-sm font-medium text-text-primary">
          Job role
          <select name="jobRoleId" className={field}>
            <option value="">No role</option>
            {jobRoles.data?.filter((role) => role.active).map((role) => (
              <option key={role.id} value={role.id}>
                {role.name}
              </option>
            ))}
          </select>
        </label>
        <label className="block text-sm font-medium text-text-primary">
          Requirement IDs, if any
          <input name="codes" placeholder="REQ-001, REQ-002" className={field} />
        </label>
        {add.error && (
          <p role="alert" className="text-sm text-error-text">
            {add.error instanceof ApiError ? add.error.message : 'The story wasn’t added. Try again.'}
          </p>
        )}
        <div className="flex justify-end gap-2">
          <button type="button" className={quietButton} onClick={onClose}>
            Cancel
          </button>
          <button type="submit" className={primaryButton} disabled={add.isPending}>
            Add story
          </button>
        </div>
      </form>
    </Dialog>
  )
}
