import { useCoverage } from './useRequirements'

const STATUS_LABELS = {
  FULL: 'Covered',
  PARTIAL: 'Needs attention',
  UNCOVERED: 'No story',
  UNRESOLVED: 'Unclear',
  CONSTRAINT: 'Constraint',
} as const

export function CoveragePanel({ orgId, documentId }: { orgId: string; documentId: string }) {
  const coverage = useCoverage(orgId, documentId)
  const data = coverage.data
  if (!data?.total) return null
  const open = data.requirements.filter((item) => item.status !== 'FULL' && item.status !== 'CONSTRAINT')
  return (
    <div className="mt-3 rounded-lg border border-border bg-surface px-4 py-3 text-sm">
      <p className="font-medium text-text-primary">
        {data.full} of {data.total - data.constraints} requirements covered · {data.partial} need attention ·{' '}
        {data.uncovered} with no story · {data.unresolved} unclear
      </p>
      <p className="mt-1 text-xs text-text-meta">
        This checks the extracted requirements only. Check the unclaimed lines for anything extraction missed.
      </p>
      {open.length > 0 && (
        <details className="mt-2">
          <summary className="cursor-pointer">Requirements not fully covered ({open.length})</summary>
          <ul className="mt-2 space-y-1 break-words">
            {open.map((item) => (
              <li key={item.code}>
                <span className="font-mono text-xs text-text-meta">{item.code}</span> {item.title}:{' '}
                {STATUS_LABELS[item.status]}
              </li>
            ))}
          </ul>
        </details>
      )}
      {data.issues.length > 0 && (
        <details className="mt-2">
          <summary className="cursor-pointer">Problems found in stories ({data.issues.length})</summary>
          <ul className="mt-2 space-y-1 break-words">
            {data.issues.map((issue) => (
              <li key={`${issue.storyId}-${issue.problem}`}>
                {issue.title}: {issue.problem}
              </li>
            ))}
          </ul>
        </details>
      )}
    </div>
  )
}
