import { STATUS_LABELS, type Task } from '../tasks/useTasks'
import { SEVERITY_LABELS, useSourceTask, useTaskDefects } from './useDefects'

const linkButton = 'text-left font-medium break-words text-text-primary underline'

/** How a task and its defects point at each other. The panel opens whatever is chosen. */
export function DefectLinks({
  orgId,
  task,
  canReport,
  onReport,
  onOpen,
}: {
  orgId: string
  task: Task
  canReport: boolean
  onReport?(): void
  onOpen(task: Task): void
}) {
  const done = task.status === 'DONE'
  const source = useSourceTask(orgId, task.projectId, task.defectOfTaskId)
  const defects = useTaskDefects(orgId, task.projectId, task.id, done)

  return (
    <>
      {source.data && (
        <p className="mt-4 text-sm">
          <button type="button" className={linkButton} onClick={() => onOpen(source.data)}>
            Defect of {source.data.title}
          </button>
        </p>
      )}
      {done && (
        <section aria-label="Defects" className="mt-6 border-t border-border pt-5 text-sm">
          <h3 className="text-base font-semibold text-text-primary">Defects</h3>
          {defects.isError && <p className="mt-2 text-text-meta">Defects didn’t load.</p>}
          {defects.data?.length === 0 && <p className="mt-2 text-text-meta">No defects reported.</p>}
          <ul className="mt-2 flex flex-col gap-1">
            {defects.data?.map((defect) => (
              <li key={defect.id}>
                <button type="button" className={linkButton} onClick={() => onOpen(defect)}>
                  {defect.title}
                </button>
                <span className="text-text-meta">
                  {' '}
                  {defect.severity && SEVERITY_LABELS[defect.severity]}, {STATUS_LABELS[defect.status]}
                </span>
              </li>
            ))}
          </ul>
          {canReport && (
            <button type="button"
              className="mt-3 rounded-md border border-border px-3 py-2 text-sm text-text-secondary hover:text-text-primary"
              onClick={onReport}>
              Report defect
            </button>
          )}
        </section>
      )}
    </>
  )
}
