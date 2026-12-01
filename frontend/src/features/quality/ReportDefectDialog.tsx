import { useState, type FormEvent } from 'react'
import { ApiError } from '../../api/client'
import { Dialog } from '../../components/Dialog'
import type { Task } from '../tasks/useTasks'
import { DefectFields, type DefectValues } from './DefectFields'
import { useReportDefect } from './useDefects'

const fieldClass =
  'w-full rounded-md border border-border bg-surface-low px-3 py-2 text-sm text-text-primary aria-invalid:border-error'

export function ReportDefectDialog({
  orgId,
  source,
  onCancel,
  onReported,
}: {
  orgId: string
  source: Task
  onCancel(): void
  onReported(defect: Task): void
}) {
  const report = useReportDefect(orgId, source.projectId, source.id)
  const [title, setTitle] = useState(`Defect: ${source.title}`.slice(0, 200))
  const [values, setValues] = useState<DefectValues>({
    severity: '',
    stepsToReproduce: '',
    expectedResult: '',
    actualResult: '',
  })
  const [errors, setErrors] = useState<{ title?: string; severity?: string; form?: string }>({})

  async function submit(event: FormEvent) {
    event.preventDefault()
    const next = {
      title: title.trim() ? undefined : 'Enter a title.',
      severity: values.severity ? undefined : 'Choose a severity.',
    }
    setErrors(next)
    if (next.title || !values.severity) return
    try {
      onReported(
        await report.mutateAsync({
          title: title.trim(),
          severity: values.severity,
          stepsToReproduce: values.stepsToReproduce.trim() || null,
          expectedResult: values.expectedResult.trim() || null,
          actualResult: values.actualResult.trim() || null,
        }),
      )
    } catch (caught) {
      setErrors({
        form:
          caught instanceof ApiError && caught.problem.detail
            ? caught.problem.detail
            : 'The defect wasn’t reported. Check your connection and try again.',
      })
    }
  }

  return (
    <Dialog title="Report defect" onClose={onCancel}>
      <form className="mt-4 flex max-h-[70dvh] flex-col gap-3 overflow-y-auto" noValidate onSubmit={submit}>
        <div className="flex flex-col gap-1.5">
          <label htmlFor="defect-title" className="text-sm font-medium text-text-primary">Title</label>
          <input
            id="defect-title"
            className={fieldClass}
            maxLength={200}
            value={title}
            aria-invalid={errors.title ? true : undefined}
            onChange={(event) => setTitle(event.target.value)}
          />
          {errors.title && <p className="text-sm text-error-text">{errors.title}</p>}
        </div>
        <DefectFields idPrefix="report" values={values} severityError={errors.severity} onChange={setValues} />
        {errors.form && <p role="alert" className="text-sm text-error-text">{errors.form}</p>}
        <div className="flex justify-end gap-3">
          <button type="button" className="rounded-md px-3 py-2 text-sm text-text-secondary hover:text-text-primary"
            onClick={onCancel}>
            Cancel
          </button>
          <button type="submit" disabled={report.isPending}
            className="rounded-md bg-primary px-4 py-2 text-sm font-medium text-on-primary hover:bg-primary-hover disabled:opacity-60">
            Report
          </button>
        </div>
      </form>
    </Dialog>
  )
}
