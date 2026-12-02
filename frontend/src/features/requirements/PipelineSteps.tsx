import type { Pipeline } from './usePipeline'

const STAGES = {
  REQUIREMENTS: 'Requirements',
  ANALYSIS: 'Analysis',
  DECISIONS: 'Essential questions',
  STORIES: 'Stories',
} as const

const STATES = {
  DONE: ['Done', 'text-success'],
  READY: ['Ready', 'text-info'],
  BLOCKED: ['Waiting', 'text-text-meta'],
  RUNNING: ['Running', 'text-info'],
  FAILED: ['Failed', 'text-error-text'],
} as const

/** The order of work on this document, and what is holding up each step. */
export function PipelineSteps({ pipeline }: { pipeline: Pipeline | undefined }) {
  if (!pipeline?.stages) return null
  return (
    <ol aria-label="Steps" className="mb-5 grid gap-2 sm:grid-cols-4">
      {pipeline.stages.map((item, index) => (
        <li key={item.stage} className="rounded-lg border border-border bg-surface px-3 py-2 text-sm">
          <span className="block font-medium text-text-primary">
            {index + 1}. {STAGES[item.stage]}
          </span>
          <span className={`block ${STATES[item.state][1]}`}>{STATES[item.state][0]}</span>
          {item.reason && <span className="mt-1 block text-xs break-words text-text-meta">{item.reason}</span>}
        </li>
      ))}
    </ol>
  )
}
