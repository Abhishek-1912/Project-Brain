import { SEVERITIES, SEVERITY_LABELS, type Severity } from './useDefects'

const fieldClass =
  'w-full rounded-md border border-border bg-surface-low px-3 py-2 text-sm text-text-primary aria-invalid:border-error disabled:text-text-disabled'
const labelClass = 'text-sm font-medium text-text-primary'

export interface DefectValues {
  severity: Severity | ''
  stepsToReproduce: string
  expectedResult: string
  actualResult: string
}

const TEXTS = [
  ['stepsToReproduce', 'Steps to reproduce'],
  ['expectedResult', 'Expected result'],
  ['actualResult', 'Actual result'],
] as const

export function DefectFields({
  idPrefix,
  values,
  severityError,
  onChange,
}: {
  idPrefix: string
  values: DefectValues
  severityError?: string
  onChange(values: DefectValues): void
}) {
  return (
    <>
      <div className="flex flex-col gap-1.5">
        <label htmlFor={`${idPrefix}-severity`} className={labelClass}>Severity</label>
        <select
          id={`${idPrefix}-severity`}
          className={fieldClass}
          value={values.severity}
          aria-invalid={severityError ? true : undefined}
          aria-describedby={severityError ? `${idPrefix}-severity-error` : undefined}
          onChange={(event) => onChange({ ...values, severity: event.target.value as Severity | '' })}
        >
          {!values.severity && <option value="">Choose a severity</option>}
          {SEVERITIES.map((severity) => (
            <option key={severity} value={severity}>{SEVERITY_LABELS[severity]}</option>
          ))}
        </select>
        {severityError && (
          <p id={`${idPrefix}-severity-error`} className="text-sm text-error-text">{severityError}</p>
        )}
      </div>
      {TEXTS.map(([field, label]) => (
        <div key={field} className="flex flex-col gap-1.5">
          <label htmlFor={`${idPrefix}-${field}`} className={labelClass}>{label}</label>
          <textarea
            id={`${idPrefix}-${field}`}
            className={`${fieldClass} min-h-16 resize-y`}
            maxLength={4000}
            value={values[field]}
            onChange={(event) => onChange({ ...values, [field]: event.target.value })}
          />
        </div>
      ))}
    </>
  )
}
